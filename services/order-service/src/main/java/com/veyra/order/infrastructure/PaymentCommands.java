package com.veyra.order.infrastructure;

import com.veyra.order.domain.Money;
import com.veyra.order.domain.Order;
import com.veyra.order.domain.OrderSaga.RefundReason;
import com.veyra.platform.messaging.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/payment. */
@Component
public class PaymentCommands {

    private static final String TOPIC = "veyra.payment.commands";

    public enum CancelReason { EXPIRED, ORDER_CANCELLED }

    record InitiatePayment(UUID orderId, UUID customerId, Money amount, Instant payBefore) {
    }

    record CancelPayment(UUID orderId, CancelReason reason) {
    }

    record RefundPayment(UUID orderId, UUID refundId, Money amount, RefundReason reason) {
    }

    private final Outbox outbox;

    PaymentCommands(Outbox outbox) {
        this.outbox = outbox;
    }

    public void initiate(Order order, Instant payBefore) {
        publish(order, "InitiatePayment",
                new InitiatePayment(order.getId(), order.getCustomerId(), order.getTotal(), payBefore));
    }

    public void cancel(Order order, CancelReason reason) {
        publish(order, "CancelPayment", new CancelPayment(order.getId(), reason));
    }

    /** Always the whole amount: the brief has no partial refunds. */
    public void refund(Order order, UUID refundId, RefundReason reason) {
        publish(order, "RefundPayment", new RefundPayment(order.getId(), refundId, order.getTotal(), reason));
    }

    private void publish(Order order, String type, Object payload) {
        outbox.publish(TOPIC, order.getId(), order.getId(), type, 1, payload);
    }
}
