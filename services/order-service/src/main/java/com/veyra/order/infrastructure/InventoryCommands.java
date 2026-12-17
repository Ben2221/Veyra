package com.veyra.order.infrastructure;

import com.veyra.order.domain.Order;
import com.veyra.order.domain.OrderStatus;
import com.veyra.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/inventory. */
@Component
public class InventoryCommands {

    private static final String TOPIC = "veyra.inventory.commands";

    record Line(String sku, int quantity) {
    }

    record ReserveInventory(UUID orderId, List<Line> lines) {
    }

    record CommitReservation(UUID orderId, UUID reservationId) {
    }

    record ReleaseInventory(UUID orderId, String reason) {
    }

    private final Outbox outbox;

    InventoryCommands(Outbox outbox) {
        this.outbox = outbox;
    }

    public void reserve(Order order) {
        List<Line> lines = order.getLines().stream()
                .map(line -> new Line(line.getSku(), line.getQuantity())).toList();
        outbox.publish(TOPIC, order.getId(), order.getId(), "ReserveInventory", 1,
                new ReserveInventory(order.getId(), lines));
    }

    public void commit(Order order, UUID reservationId) {
        outbox.publish(TOPIC, order.getId(), order.getId(), "CommitReservation", 1,
                new CommitReservation(order.getId(), reservationId));
    }

    public void release(Order order) {
        String reason = order.getStatus() == OrderStatus.FAILED ? "PAYMENT_FAILED" : "ORDER_CANCELLED";
        outbox.publish(TOPIC, order.getId(), order.getId(), "ReleaseInventory", 1,
                new ReleaseInventory(order.getId(), reason));
    }
}
