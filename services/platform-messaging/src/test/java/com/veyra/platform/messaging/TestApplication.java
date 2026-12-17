package com.veyra.platform.messaging;

import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;

/** A small service that uses the library the way a real one does. */
@SpringBootApplication
@Import({MessagingConfiguration.class, Outbox.class, OutboxPublisher.class, Inbox.class, TestApplication.Listener.class})
class TestApplication {

    static final String TOPIC = "veyra.order.events";
    static final String DEAD_LETTERS = TOPIC + ".cart.dlt";

    /** @param failures how many deliveries fail before one succeeds */
    record Payload(@NotNull UUID orderId, int failures) {
    }

    static class Listener implements TopicListener {

        final Map<UUID, Integer> deliveries = new ConcurrentHashMap<>();
        private final MessageDispatcher dispatcher;
        private final JdbcClient jdbc;
        private final Map<String, Consumer<Message>> handlers;

        Listener(MessageDispatcher dispatcher, Inbox inbox, JdbcClient jdbc) {
            this.dispatcher = dispatcher;
            this.jdbc = jdbc;
            this.handlers = Map.of("OrderConfirmed", inbox.once(this::handle));
        }

        @Override
        public String topic() {
            return TOPIC;
        }

        @Override
        @KafkaListener(topics = TOPIC)
        public void receive(ConsumerRecord<String, String> record) {
            dispatcher.dispatch(record, handlers);
        }

        private void handle(Message message) {
            Payload payload = message.payload(1, Payload.class);
            jdbc.sql("insert into effects (order_id) values (:id)").param("id", payload.orderId()).update();
            // Fails after writing, so that the test sees whether the write is undone.
            if (deliveries.merge(payload.orderId(), 1, Integer::sum) <= payload.failures()) {
                throw new IllegalArgumentException("Planned failure");
            }
        }
    }
}
