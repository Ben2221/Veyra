package com.veyra.inventory.reservation;

import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Removes goods from the stock once they have left the warehouse. */
@Component
class ShipmentEventListener implements TopicListener {

    private static final String TOPIC = "veyra.fulfillment.events";

    record ShipmentCreated(@NotNull UUID orderId) {
    }

    private final MessageDispatcher dispatcher;
    private final ReservationService reservations;
    private final Map<String, Consumer<Message>> handlers;

    ShipmentEventListener(MessageDispatcher dispatcher, Inbox inbox, ReservationService reservations) {
        this.dispatcher = dispatcher;
        this.reservations = reservations;
        this.handlers = Map.of("ShipmentCreated", inbox.once(this::shipped));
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

    private void shipped(Message message) {
        reservations.fulfil(message.payload(1, ShipmentCreated.class).orderId());
    }
}
