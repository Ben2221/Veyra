package com.veyra.order.api;

import com.veyra.order.application.OrderSagaService;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Passes Inventory's replies to the saga. */
@Component
class InventoryEventListener {

    record InventoryReserved(@NotNull UUID orderId, @NotNull UUID reservationId, @NotNull UUID warehouseId) {
    }

    record InventoryReservationFailed(@NotNull UUID orderId) {
    }

    record InventoryReleased(@NotNull UUID orderId, @NotNull String reason) {
    }

    private final MessageDispatcher dispatcher;
    private final OrderSagaService saga;
    private final Map<String, Consumer<Message>> handlers;

    InventoryEventListener(MessageDispatcher dispatcher, Inbox inbox, OrderSagaService saga) {
        this.dispatcher = dispatcher;
        this.saga = saga;
        this.handlers = Map.of(
                "InventoryReserved", inbox.once(this::reserved),
                "InventoryReservationFailed", inbox.once(this::reservationFailed),
                "InventoryReleased", inbox.once(this::released));
    }

    @KafkaListener(topics = "veyra.inventory.events")
    void receive(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record, handlers);
    }

    private void reserved(Message message) {
        InventoryReserved event = message.payload(1, InventoryReserved.class);
        saga.inventoryReserved(event.orderId(), event.reservationId(), event.warehouseId(), message.eventId());
    }

    private void reservationFailed(Message message) {
        saga.inventoryReservationFailed(message.payload(1, InventoryReservationFailed.class).orderId(),
                message.eventId());
    }

    private void released(Message message) {
        InventoryReleased event = message.payload(1, InventoryReleased.class);
        // An expired hold is not a reply to a command. The saga's own deadline deals with the order.
        if (!event.reason().equals("EXPIRED")) {
            saga.inventoryReleased(event.orderId(), message.eventId());
        }
    }
}
