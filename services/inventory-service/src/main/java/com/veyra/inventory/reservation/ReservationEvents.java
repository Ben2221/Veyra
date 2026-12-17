package com.veyra.inventory.reservation;

import com.veyra.platform.messaging.Outbox;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** What Inventory tells the Order Service. Contracts: contracts/messages/inventory. */
@Component
class ReservationEvents {

    private static final String TOPIC = "veyra.inventory.events";

    record InventoryReserved(UUID orderId, UUID reservationId, UUID warehouseId, Instant expiresAt,
            List<Reservation.Line> lines) {
    }

    record InventoryReservationFailed(UUID orderId, ReserveResult.Reason reason, List<String> unavailableSkus) {
    }

    record InventoryCommitted(UUID orderId, UUID reservationId, UUID warehouseId) {
    }

    record InventoryCommitFailed(UUID orderId, UUID reservationId, List<String> unavailableSkus) {
    }

    record InventoryReleased(UUID orderId, UUID reservationId, String reason) {
    }

    private final Outbox outbox;

    ReservationEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    void reserveAnswered(UUID orderId, ReserveResult result) {
        switch (result) {
            case ReserveResult.Reserved(Reservation held) -> publish(orderId, "InventoryReserved",
                    new InventoryReserved(orderId, held.id(), held.warehouseId(), held.expiresAt(), held.lines()));
            case ReserveResult.Rejected(ReserveResult.Reason reason, List<String> skus) -> publish(orderId,
                    "InventoryReservationFailed", new InventoryReservationFailed(orderId, reason, skus));
        }
    }

    void commitAnswered(UUID orderId, UUID reservationId, CommitResult result) {
        switch (result) {
            case CommitResult.Committed(Reservation committed) -> publish(orderId, "InventoryCommitted",
                    new InventoryCommitted(orderId, committed.id(), committed.warehouseId()));
            case CommitResult.Failed(List<String> skus) -> publish(orderId, "InventoryCommitFailed",
                    new InventoryCommitFailed(orderId, reservationId, skus));
        }
    }

    /** @param reservationId null if the order was never reserved */
    void released(UUID orderId, UUID reservationId, String reason) {
        publish(orderId, "InventoryReleased", new InventoryReleased(orderId, reservationId, reason));
    }

    private void publish(UUID orderId, String type, Object payload) {
        outbox.publish(TOPIC, orderId, orderId, type, 1, payload);
    }
}
