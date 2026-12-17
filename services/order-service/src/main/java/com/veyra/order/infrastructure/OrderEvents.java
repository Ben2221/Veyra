package com.veyra.order.infrastructure;

import com.veyra.order.domain.Money;
import com.veyra.order.domain.Order;
import com.veyra.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/order. OrderConfirmed follows with payment. */
@Component
public class OrderEvents {

    private static final String TOPIC = "veyra.order.events";

    record Line(String sku, String productName, int quantity, Money unitPrice) {
    }

    record OrderCreated(UUID orderId, String orderNumber, UUID customerId, String contactEmail, Money total,
            List<Line> lines) {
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

    /** Nothing can have been paid yet, and only the customer can cancel. Both change in Phase 5. */
    public void cancelled(Order order) {
        publish(order, "OrderCancelled", new OrderCancelled(order.getId(), order.getCustomerId(), "CUSTOMER", false));
    }

    public void failed(Order order, String reason) {
        publish(order, "OrderFailed", new OrderFailed(order.getId(), order.getCustomerId(), reason));
    }

    private void publish(Order order, String type, Object payload) {
        outbox.publish(TOPIC, order.getId(), order.getId(), type, 1, payload);
    }
}
