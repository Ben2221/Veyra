package com.veyra.order.infrastructure;

import com.veyra.order.domain.Money;
import com.veyra.order.domain.Order;
import com.veyra.platform.messaging.Outbox;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/order. */
@Component
public class OrderEvents {

    private static final String TOPIC = "veyra.order.events";

    record Line(String sku, String productName, int quantity, Money unitPrice) {
    }

    record OrderCreated(UUID orderId, String orderNumber, UUID customerId, String contactEmail, Money total,
            List<Line> lines) {
    }

    record OrderConfirmed(UUID orderId, UUID customerId, UUID cartId, Money total, Instant confirmedAt) {
    }

    record OrderCancelled(UUID orderId, UUID customerId, String requestedBy, boolean refundRequired) {
    }

    record OrderFailed(UUID orderId, UUID customerId, String reason) {
    }

    private final Outbox outbox;

    OrderEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    public void created(Order order) {
        List<Line> lines = order.getLines().stream()
                .map(line -> new Line(line.getSku(), line.getProductName(), line.getQuantity(), line.getUnitPrice()))
                .toList();
        publish(order, "OrderCreated", new OrderCreated(order.getId(), order.getOrderNumber(), order.getCustomerId(),
                order.getContactEmail(), order.getTotal(), lines));
    }

    public void confirmed(Order order) {
        publish(order, "OrderConfirmed", new OrderConfirmed(order.getId(), order.getCustomerId(), order.getCartId(),
                order.getTotal(), Instant.now()));
    }

    /** Only the customer can cancel so far. */
    public void cancelled(Order order, boolean refundRequired) {
        publish(order, "OrderCancelled",
                new OrderCancelled(order.getId(), order.getCustomerId(), "CUSTOMER", refundRequired));
    }

    public void failed(Order order, String reason) {
        publish(order, "OrderFailed", new OrderFailed(order.getId(), order.getCustomerId(), reason));
    }

    private void publish(Order order, String type, Object payload) {
        outbox.publish(TOPIC, order.getId(), order.getId(), type, 1, payload);
    }
}
