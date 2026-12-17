package com.veyra.platform.messaging;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.RetriableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Sends stored messages to Kafka, at least once and in order per topic and key. See
 * docs/saga-pattern.md#transactional-outbox.
 *
 * <p>It has its own thread, because waiting for an unreachable broker must not delay the other
 * scheduled jobs of the service.
 */
public class OutboxPublisher implements SmartLifecycle {

    static final int MAX_ATTEMPTS = 10;
    private static final int BATCH_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);

    private record Stored(long id, String topic, String key, String envelope, String traceparent) {
    }

    private record Stream(String topic, String key) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, String> kafka;
    private final Duration interval;
    private ThreadPoolTaskScheduler scheduler;

    public OutboxPublisher(JdbcClient jdbc, PlatformTransactionManager transactions,
            KafkaTemplate<String, String> kafka, MeterRegistry meters,
            @Value("${veyra.outbox.interval}") Duration interval) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.kafka = kafka;
        this.interval = interval;
        Gauge.builder("veyra.outbox.oldest.seconds", this, OutboxPublisher::ageOfOldest)
                .description("Age of the oldest message that waits to be sent").register(meters);
        Gauge.builder("veyra.outbox.parked", this, OutboxPublisher::countParked)
                .description("Messages that could not be sent and block later ones with the same key")
                .register(meters);
    }

    @Override
    public synchronized void start() {
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setThreadNamePrefix("outbox-");
        scheduler.setWaitForTasksToCompleteOnShutdown(true);
        scheduler.setAwaitTerminationSeconds(20);
        scheduler.initialize();
        scheduler.scheduleWithFixedDelay(this::publishAll, interval);
    }

    @Override
    public synchronized void stop() {
        scheduler.shutdown();
        scheduler = null;
    }

    @Override
    public synchronized boolean isRunning() {
        return scheduler != null;
    }

    private void publishAll() {
        while (publishBatch() == BATCH_SIZE) {
            // A full batch suggests that more are waiting.
        }
    }

    /** @return how many messages were sent */
    int publishBatch() {
        return transaction.execute(status -> {
            if (!isOnlyPublisher()) {
                return 0;
            }
            List<Long> sent = send(findWaiting());
            if (!sent.isEmpty()) {
                jdbc.sql("update outbox_messages set published_at = now() where id in (:ids)")
                        .param("ids", sent).update();
            }
            return sent.size();
        });
    }

    /** Two publishers could send messages with the same key in the wrong order. */
    private boolean isOnlyPublisher() {
        return jdbc.sql("select pg_try_advisory_xact_lock(hashtextextended('veyra.outbox', 0))")
                .query(Boolean.class).single();
    }

    /**
     * Searches for unpublished rows, never for IDs above the last one sent: a lower ID can become
     * visible after a higher one, because IDs are assigned before commit.
     */
    private List<Stored> findWaiting() {
        return jdbc.sql("""
                select id, topic, partition_key, envelope::text as envelope, traceparent
                from outbox_messages waiting
                where published_at is null and parked_at is null
                  and not exists (
                      select 1 from outbox_messages parked
                      where parked.published_at is null and parked.parked_at is not null
                        and parked.topic = waiting.topic and parked.partition_key = waiting.partition_key
                        and parked.id < waiting.id)
                order by id limit :limit
                """)
                .param("limit", BATCH_SIZE)
                .query((row, number) -> new Stored(row.getLong("id"), row.getString("topic"),
                        row.getString("partition_key"), row.getString("envelope"), row.getString("traceparent")))
                .list();
    }

    /**
     * Sends one message per key at a time. The next one with that key follows only after the
     * broker has acknowledged the previous one, so a failure cannot let it overtake.
     */
    private List<Long> send(List<Stored> messages) {
        Map<Stream, Deque<Stored>> byKey = new LinkedHashMap<>();
        for (Stored message : messages) {
            byKey.computeIfAbsent(new Stream(message.topic(), message.key()), key -> new ArrayDeque<>()).add(message);
        }
        List<Long> sent = new ArrayList<>();
        Collection<Deque<Stored>> queues = byKey.values();
        boolean brokerAvailable = true;
        while (brokerAvailable && !queues.isEmpty()) {
            Map<Stored, CompletableFuture<?>> round = new LinkedHashMap<>();
            for (Deque<Stored> queue : queues) {
                CompletableFuture<?> result = send(queue.element());
                round.put(queue.element(), result);
                // Every further attempt would wait for the same unreachable broker.
                if (result.isCompletedExceptionally() && isTemporary(result.exceptionNow())) {
                    break;
                }
            }
            for (Map.Entry<Stored, CompletableFuture<?>> attempt : round.entrySet()) {
                Stored message = attempt.getKey();
                Deque<Stored> queue = byKey.get(new Stream(message.topic(), message.key()));
                try {
                    attempt.getValue().join();
                    sent.add(message.id());
                    queue.remove();
                } catch (CompletionException e) {
                    queue.clear();
                    if (isTemporary(e)) {
                        brokerAvailable = false;
                        log.warn("Kafka is unavailable, messages stay in the outbox: {}", rootMessage(e));
                    } else {
                        recordFailure(message, e);
                    }
                }
            }
            queues.removeIf(Deque::isEmpty);
        }
        return sent;
    }

    private CompletableFuture<?> send(Stored message) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(message.topic(), message.key(), message.envelope());
        if (message.traceparent() != null) {
            record.headers().add("traceparent", message.traceparent().getBytes(StandardCharsets.UTF_8));
        }
        try {
            return kafka.send(record);
        } catch (RuntimeException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    /** An outage does not count, or a long one would park every message. */
    private void recordFailure(Stored message, Exception failure) {
        boolean parked = jdbc.sql("""
                update outbox_messages
                   set attempts = attempts + 1,
                       parked_at = case when attempts + 1 >= :max then now() end
                 where id = :id
                returning parked_at is not null
                """)
                .param("max", MAX_ATTEMPTS).param("id", message.id()).query(Boolean.class).single();
        if (parked) {
            log.error("Parked outbox message {} for {} after {} attempts: {}", message.id(), message.topic(),
                    MAX_ATTEMPTS, rootMessage(failure));
        }
    }

    private static boolean isTemporary(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof RetriableException) {
                return true;
            }
        }
        return false;
    }

    private static String rootMessage(Throwable failure) {
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        return root.getClass().getSimpleName() + ": " + root.getMessage();
    }

    private double ageOfOldest() {
        return jdbc.sql("""
                select coalesce(extract(epoch from now() - min(created_at)), 0)
                from outbox_messages where published_at is null and parked_at is null
                """).query(Double.class).single();
    }

    private double countParked() {
        return jdbc.sql("""
                select count(*) from outbox_messages where published_at is null and parked_at is not null
                """).query(Double.class).single();
    }

    @Scheduled(cron = "0 0 3 * * *")
    public void deleteOldMessages() {
        jdbc.sql("delete from outbox_messages where published_at < now() - interval '3 days'").update();
    }
}
