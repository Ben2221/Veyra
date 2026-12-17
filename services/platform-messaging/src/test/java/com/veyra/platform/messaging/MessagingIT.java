package com.veyra.platform.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.veyra.platform.messaging.TestApplication.Payload;
import com.veyra.test.TestContainers;
import com.veyra.test.TestKafka;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The publisher's own schedule is idle; tests call it themselves. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "veyra.outbox.interval=PT1H", "veyra.messaging.retry-interval=10ms"})
class MessagingIT {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    @Autowired
    Outbox outbox;
    @Autowired
    OutboxPublisher publisher;
    @Autowired
    TestApplication.Listener listener;
    @Autowired
    DeadLetters deadLetters;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    PlatformTransactionManager transactions;
    @Autowired
    MeterRegistry meters;

    private final UUID order = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
    }

    @BeforeEach
    void emptyOutbox() {
        jdbc.sql("delete from outbox_messages").update();
    }

    @Test
    void onlyCommittedChangesAreAnnounced() {
        transaction().executeWithoutResult(status -> {
            store(order, new Payload(order, 0));
            status.setRollbackOnly();
        });
        assertThat(publisher.publishBatch()).isZero();
        assertThatThrownBy(() -> store(order, new Payload(order, 0)))
                .isInstanceOf(IllegalTransactionStateException.class);

        UUID correlation = UUID.randomUUID();
        Correlation.with(correlation, () -> commit(new Payload(order, 0)));
        assertThat(publisher.publishBatch()).isOne();
        assertThat(publisher.publishBatch()).isZero();

        assertThat(TestKafka.values(TestApplication.TOPIC, order)).singleElement().asString()
                .contains("OrderConfirmed", correlation.toString());
        awaitEffects(order);
    }

    /** The publisher stops after Kafka accepted the message but before it could record that. */
    @Test
    void aMessageThatIsSentTwiceHasOneEffect() {
        commit(new Payload(order, 0));
        transaction().executeWithoutResult(status -> {
            assertThat(publisher.publishBatch()).isOne();
            status.setRollbackOnly();
        });
        assertThat(publisher.publishBatch()).isOne();
        assertThat(TestKafka.values(TestApplication.TOPIC, order)).hasSize(2);

        // A later message with the same key proves that both copies were handled.
        UUID later = UUID.randomUUID();
        transaction().executeWithoutResult(status -> store(order, new Payload(later, 0)));
        publisher.publishBatch();
        awaitEffects(later);
        assertThat(effects(order)).isEqualTo(1);
    }

    @Test
    void messagesWithOneKeyKeepTheirOrder() {
        List<UUID> orders = IntStream.range(0, 250).mapToObj(i -> UUID.randomUUID()).toList();
        for (UUID each : orders) {
            transaction().executeWithoutResult(status -> store(order, new Payload(each, 0)));
        }
        assertThat(publisher.publishBatch()).isEqualTo(100);
        assertThat(publisher.publishBatch()).isEqualTo(100);
        assertThat(publisher.publishBatch()).isEqualTo(50);

        List<String> values = TestKafka.values(TestApplication.TOPIC, order);
        assertThat(values).hasSize(250);
        for (int i = 0; i < 250; i++) {
            assertThat(values.get(i)).contains(orders.get(i).toString());
        }
    }

    @Test
    void aMessageThatCannotBeSentIsParkedAndBlocksOnlyItsKey() {
        UUID other = UUID.randomUUID();
        // Larger than the producer's limit of 1 MiB.
        transaction().executeWithoutResult(status -> {
            store(order, Map.of("orderId", order, "filler", "x".repeat(2_000_000)));
            store(order, new Payload(order, 0));
            store(other, new Payload(other, 0));
        });

        assertThat(publisher.publishBatch()).isOne();
        assertThat(TestKafka.values(TestApplication.TOPIC, other)).hasSize(1);
        for (int attempt = 2; attempt <= OutboxPublisher.MAX_ATTEMPTS + 1; attempt++) {
            assertThat(publisher.publishBatch()).isZero();
        }

        assertThat(jdbc.sql("select attempts from outbox_messages where parked_at is not null")
                .query(Integer.class).list()).containsExactly(OutboxPublisher.MAX_ATTEMPTS);
        assertThat(TestKafka.values(TestApplication.TOPIC, order)).isEmpty();
        assertThat(meters.get("veyra.outbox.parked").gauge().value()).isEqualTo(1);
        assertThat(meters.get("veyra.outbox.oldest.seconds").gauge().value()).isPositive();
    }

    @Test
    void anOutageDelaysMessagesButNeverParksThem() {
        commit(new Payload(order, 0));
        var unreachable = new DefaultKafkaProducerFactory<String, String>(Map.of(
                "bootstrap.servers", "localhost:1", "max.block.ms", 200,
                "key.serializer", StringSerializer.class, "value.serializer", StringSerializer.class));
        OutboxPublisher cutOff = new OutboxPublisher(jdbc, transactions, new KafkaTemplate<>(unreachable),
                new SimpleMeterRegistry(), Duration.ofHours(1));
        for (int attempt = 0; attempt <= OutboxPublisher.MAX_ATTEMPTS; attempt++) {
            assertThat(cutOff.publishBatch()).isZero();
        }
        unreachable.destroy();

        assertThat(publisher.publishBatch()).isOne();
        awaitEffects(order);
    }

    @Test
    void onlyOneInstancePublishesAtATime() throws Exception {
        commit(new Payload(order, 0));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        try (var thread = Executors.newSingleThreadExecutor()) {
            var first = thread.submit(() -> transaction().execute(status -> {
                int sent = publisher.publishBatch();
                locked.countDown();
                waitFor(finish);
                return sent;
            }));
            locked.await();
            assertThat(publisher.publishBatch()).isZero();
            finish.countDown();
            assertThat(first.get()).isOne();
        }
        assertThat(publisher.publishBatch()).isZero();
    }

    @Test
    void aTemporaryFailureIsRetriedWithoutASecondEffect() {
        commit(new Payload(order, 3));
        publisher.publishBatch();

        awaitEffects(order);
        assertThat(listener.deliveries.get(order)).isEqualTo(4);
        assertThat(TestKafka.values(TestApplication.DEAD_LETTERS, order)).isEmpty();
    }

    @Test
    void aLastingFailureEndsInTheDeadLetterTopicAndUnblocksThePartition() {
        double before = meters.get("veyra.dead.letters").counter().count();
        commit(new Payload(order, Integer.MAX_VALUE));
        UUID next = UUID.randomUUID();
        transaction().executeWithoutResult(status -> store(order, new Payload(next, 0)));
        publisher.publishBatch();

        awaitEffects(next);
        // The first delivery and five retries.
        assertThat(listener.deliveries.get(order)).isEqualTo(6);
        assertThat(effects(order)).isZero();
        assertThat(TestKafka.values(TestApplication.DEAD_LETTERS, order)).hasSize(1);
        assertThat(meters.get("veyra.dead.letters").counter().count()).isGreaterThanOrEqualTo(before + 1);
    }

    @Test
    void replaysDeadLettersOnce() {
        UUID hopeless = UUID.randomUUID();
        // Fails for the first delivery and five retries, and succeeds afterwards.
        commit(new Payload(order, 6));
        commit(new Payload(hopeless, Integer.MAX_VALUE));
        publisher.publishBatch();
        await().atMost(TIMEOUT).until(() -> deadLetterKeys().containsAll(List.of(order, hopeless)));

        // Listing changes nothing.
        assertThat(deadLetterKeys()).contains(order, hopeless);
        DeadLetters.Replay replay;
        do {
            replay = deadLetters.replay(UUID.randomUUID());
            assertThat(replay.succeeded() + replay.failed()).isPositive();
        } while (replay.remaining() > 0);
        assertThat(effects(order)).isEqualTo(1);
        assertThat(deadLetterKeys()).contains(hopeless).doesNotContain(order);
    }

    @Test
    void unreadableMessagesAreNotRetried() {
        String envelope = """
                {"eventId": "%s", "eventType": "OrderConfirmed", "eventVersion": %d, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null, "payload": %s}
                """;
        List<String> unreadable = List.of(
                "not json",
                "{}",
                envelope.formatted(UUID.randomUUID(), 2, order, order, "{\"orderId\": \"" + order + "\"}"),
                envelope.formatted(UUID.randomUUID(), 1, order, order, "{\"failures\": 0}"),
                envelope.formatted(UUID.randomUUID(), 1, order, order, "{\"orderId\": \"not-a-uuid\"}"));
        unreadable.forEach(value -> TestKafka.send(TestApplication.TOPIC, order, value));

        await().atMost(TIMEOUT).untilAsserted(() ->
                assertThat(TestKafka.values(TestApplication.DEAD_LETTERS, order)).containsExactlyElementsOf(unreadable));
        assertThat(listener.deliveries).doesNotContainKey(order);
    }

    @Test
    void otherEventTypesAndNewFieldsAreIgnored() {
        String envelope = """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s", "futureField": 1,
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": {"orderId": "%s", "failures": 0, "futureField": 1}}
                """;
        TestKafka.send(TestApplication.TOPIC, order,
                envelope.formatted(UUID.randomUUID(), "OrderArchived", order, order, order));
        TestKafka.send(TestApplication.TOPIC, order,
                envelope.formatted(UUID.randomUUID(), "OrderConfirmed", order, order, order));

        awaitEffects(order);
        assertThat(TestKafka.values(TestApplication.DEAD_LETTERS, order)).isEmpty();
    }

    private List<UUID> deadLetterKeys() {
        return deadLetters.list().stream().map(letter -> UUID.fromString(letter.key())).toList();
    }

    private void commit(Payload payload) {
        transaction().executeWithoutResult(status -> store(payload.orderId(), payload));
    }

    private void store(UUID key, Object payload) {
        outbox.publish(TestApplication.TOPIC, key, order, "OrderConfirmed", 1, payload);
    }

    private TransactionTemplate transaction() {
        return new TransactionTemplate(transactions);
    }

    private void awaitEffects(UUID orderId) {
        await().atMost(TIMEOUT).until(() -> effects(orderId) == 1);
    }

    private int effects(UUID orderId) {
        return jdbc.sql("select count(*) from effects where order_id = :id").param("id", orderId)
                .query(Integer.class).single();
    }

    private static void waitFor(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }
}
