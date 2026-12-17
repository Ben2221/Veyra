package com.veyra.inventory.reservation;

import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import com.veyra.platform.messaging.UnprocessableMessageException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Carries out the Order Service's commands. The stock change, the reply and the record of the
 * command are one transaction. A refusal is a normal reply and not an error.
 */
@Component
class InventoryCommandListener implements TopicListener {

    private static final String TOPIC = "veyra.inventory.commands";

    record Line(@NotBlank String sku, @Min(1) int quantity) {
    }

    record ReserveInventory(@NotNull UUID orderId, @NotEmpty List<@NotNull @Valid Line> lines) {
    }

    record CommitReservation(@NotNull UUID orderId, @NotNull UUID reservationId) {
    }

    record ReleaseInventory(@NotNull UUID orderId, @NotBlank String reason) {
    }

    private final MessageDispatcher dispatcher;
    private final ReservationService reservations;
    private final ReservationEvents events;
    private final Map<String, Consumer<Message>> handlers;

    InventoryCommandListener(MessageDispatcher dispatcher, Inbox inbox, ReservationService reservations,
            ReservationEvents events) {
        this.dispatcher = dispatcher;
        this.reservations = reservations;
        this.events = events;
        this.handlers = Map.of(
                "ReserveInventory", inbox.once(this::reserve),
                "CommitReservation", inbox.once(this::commit),
                "ReleaseInventory", inbox.once(this::release));
    }

    @Override
    public String topic() {
        return TOPIC;
    }

    /** An unknown event can be ignored, but the sender of an unknown command waits for a reply. */
    @Override
    @KafkaListener(topics = TOPIC)
    public void receive(ConsumerRecord<String, String> record) {
        if (!dispatcher.dispatch(record, handlers)) {
            throw new UnprocessableMessageException("Unknown command");
        }
    }

    private void reserve(Message message) {
        ReserveInventory command = message.payload(1, ReserveInventory.class);
        events.reserveAnswered(command.orderId(), reservations.reserve(command.orderId(), command.lines().stream()
                .map(line -> new Reservation.Line(line.sku(), line.quantity())).toList()));
    }

    private void commit(Message message) {
        CommitReservation command = message.payload(1, CommitReservation.class);
        events.commitAnswered(command.orderId(), command.reservationId(), reservations.commit(command.orderId()));
    }

    private void release(Message message) {
        ReleaseInventory command = message.payload(1, ReleaseInventory.class);
        UUID reservationId = reservations.release(command.orderId()).orElse(null);
        events.released(command.orderId(), reservationId, command.reason());
    }
}
