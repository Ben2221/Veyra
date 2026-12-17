package com.veyra.platform.messaging;

import com.veyra.platform.audit.AuditLog;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shows this service's dead letters and processes them again after their cause was repaired.
 *
 * <p>A replay calls the listener directly. Sending the message to its original topic again would
 * also reach the services that had no problem with it. The committed offset of the group
 * {@code <service>.replay} separates the letters that were dealt with from the others.
 */
public class DeadLetters {

    /** Few enough to finish before the gateway stops waiting. */
    private static final int BATCH_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(DeadLetters.class);

    /** Describes a message without its payload, which may contain personal data. */
    public record DeadLetter(String topic, long offset, String key, String eventId, String eventType, String error,
            Instant failedAt) {
    }

    /** @param remaining how many letters were there when the replay began and were not part of it */
    public record Replay(int succeeded, int failed, long remaining) {
    }

    private record Batch(List<ConsumerRecord<String, String>> records, long remaining) {
    }

    private final ConsumerFactory<String, String> consumers;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectProvider<TopicListener> listeners;
    private final ObjectProvider<AuditLog> audit;
    private final ObjectProvider<PlatformTransactionManager> transactions;
    private final JsonMapper json;
    private final String group;

    public DeadLetters(ConsumerFactory<String, String> consumers, KafkaTemplate<String, String> kafka,
            ObjectProvider<TopicListener> listeners, ObjectProvider<AuditLog> audit,
            ObjectProvider<PlatformTransactionManager> transactions, JsonMapper json,
            @Value("${spring.kafka.consumer.group-id}") String group) {
        this.consumers = consumers;
        this.kafka = kafka;
        this.listeners = listeners;
        this.audit = audit;
        this.transactions = transactions;
        this.json = json;
        this.group = group;
    }

    /** The oldest ones that were not replayed successfully. */
    public List<DeadLetter> list() {
        try (Consumer<String, String> consumer = open()) {
            return read(consumer).records().stream().map(this::describe).toList();
        }
    }

    /** A message that fails again goes to the end of the dead letter topic. */
    public synchronized Replay replay(UUID actorId) {
        Map<String, TopicListener> byTopic = listenersByDeadLetterTopic();
        try (Consumer<String, String> consumer = open()) {
            Batch batch = read(consumer);
            recordAction(actorId, batch.records().size());
            int failed = 0;
            for (ConsumerRecord<String, String> record : batch.records()) {
                try {
                    byTopic.get(record.topic()).receive(record);
                } catch (RuntimeException e) {
                    failed++;
                    log.error("Dead letter {} of {} failed again", record.offset(), record.topic(), e);
                    kafka.send(new ProducerRecord<>(record.topic(), null, record.key(), record.value(),
                            record.headers())).join();
                }
                consumer.commitSync(Map.of(new TopicPartition(record.topic(), record.partition()),
                        new OffsetAndMetadata(record.offset() + 1)));
            }
            return new Replay(batch.records().size() - failed, failed, batch.remaining());
        }
    }

    private Consumer<String, String> open() {
        Properties settings = new Properties();
        // The default would mark letters as dealt with that were only listed.
        settings.setProperty("enable.auto.commit", "false");
        settings.setProperty("auto.offset.reset", "earliest");
        settings.setProperty("default.api.timeout.ms", "5000");
        return consumers.createConsumer(group + ".replay", null, "-replay", settings);
    }

    private Batch read(Consumer<String, String> consumer) {
        List<TopicPartition> partitions = listenersByDeadLetterTopic().keySet().stream()
                .flatMap(topic -> consumer.partitionsFor(topic).stream())
                .map(partition -> new TopicPartition(partition.topic(), partition.partition())).toList();
        consumer.assign(partitions);
        Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
        Map<TopicPartition, Long> next = new HashMap<>();
        partitions.forEach(partition -> next.put(partition, consumer.position(partition)));

        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        while (records.size() < BATCH_SIZE && partitions.stream()
                .anyMatch(partition -> consumer.position(partition) < ends.get(partition))) {
            for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
                TopicPartition partition = new TopicPartition(record.topic(), record.partition());
                if (records.size() < BATCH_SIZE && record.offset() < ends.get(partition)) {
                    records.add(record);
                    next.put(partition, record.offset() + 1);
                }
            }
        }
        long remaining = partitions.stream()
                .mapToLong(partition -> Math.max(0, ends.get(partition) - next.get(partition))).sum();
        return new Batch(records, remaining);
    }

    private Map<String, TopicListener> listenersByDeadLetterTopic() {
        return listeners.stream().collect(Collectors.toMap(
                listener -> listener.topic() + "." + group + ".dlt", listener -> listener));
    }

    private DeadLetter describe(ConsumerRecord<String, String> record) {
        String eventId = null;
        String eventType = null;
        try {
            JsonNode envelope = json.readTree(record.value() == null ? "{}" : record.value());
            eventId = envelope.path("eventId").asString("");
            eventType = envelope.path("eventType").asString("");
        } catch (JacksonException e) {
            // Not being valid JSON may be the reason why it is here.
        }
        Header error = record.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN);
        return new DeadLetter(record.topic(), record.offset(), record.key(), eventId, eventType,
                error == null ? null : new String(error.value(), StandardCharsets.UTF_8),
                Instant.ofEpochMilli(record.timestamp()));
    }

    /** Cart has no database and therefore no audit log, so the action is always logged as well. */
    private void recordAction(UUID actorId, int count) {
        log.warn("User {} replays {} dead letter(s)", actorId, count);
        audit.ifAvailable(auditLog -> new TransactionTemplate(transactions.getObject()).executeWithoutResult(
                status -> auditLog.record(actorId, "DEAD_LETTERS_REPLAYED", null, Map.of("count", count))));
    }
}
