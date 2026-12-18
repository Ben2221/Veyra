package com.veyra.order.api;

import com.veyra.order.application.OrderSagaService;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Passes Fulfillment's replies and progress to the saga. */
@Component
class FulfillmentEventListener implements TopicListener {

    private static final String TOPIC = "veyra.fulfillment.events";

    record FulfillmentStarted(@NotNull UUID orderId) {
    }

    record FulfillmentCancelled(@NotNull UUID orderId) {
    }

    record FulfillmentCancellationRejected(@NotNull UUID orderId) {
    }

    record ShipmentCreated(@NotNull UUID orderId, @NotBlank String carrier, @NotBlank String trackingNumber) {
    }

    record ShipmentDelivered(@NotNull UUID orderId) {
    }

    private final MessageDispatcher dispatcher;
    private final OrderSagaService saga;
    private final Map<String, Consumer<Message>> handlers;

    FulfillmentEventListener(MessageDispatcher dispatcher, Inbox inbox, OrderSagaService saga) {
        this.dispatcher = dispatcher;
        this.saga = saga;
        this.handlers = Map.of(
                "FulfillmentStarted", inbox.once(this::started),
                "FulfillmentCancelled", inbox.once(this::cancelled),
                "FulfillmentCancellationRejected", inbox.once(this::cancellationRejected),
                "ShipmentCreated", inbox.once(this::shipped),
                "ShipmentDelivered", inbox.once(this::delivered));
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

    private void started(Message message) {
        saga.fulfillmentStarted(message.payload(1, FulfillmentStarted.class).orderId(), message.eventId());
    }

    private void cancelled(Message message) {
        saga.fulfillmentCancelled(message.payload(1, FulfillmentCancelled.class).orderId(), message.eventId());
    }

    private void cancellationRejected(Message message) {
        saga.fulfillmentCancellationRejected(
                message.payload(1, FulfillmentCancellationRejected.class).orderId(), message.eventId());
    }

    private void shipped(Message message) {
        ShipmentCreated event = message.payload(1, ShipmentCreated.class);
        saga.shipmentCreated(event.orderId(), event.carrier(), event.trackingNumber(), message.eventId());
    }

    private void delivered(Message message) {
        saga.shipmentDelivered(message.payload(1, ShipmentDelivered.class).orderId(), message.eventId());
    }
}
