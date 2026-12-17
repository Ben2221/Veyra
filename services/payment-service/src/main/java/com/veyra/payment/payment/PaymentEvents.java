package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.platform.messaging.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/payment. */
@Component
class PaymentEvents {

    private static final String TOPIC = "veyra.payment.events";

    record PaymentInitiated(UUID orderId, UUID paymentId, String provider, Money amount) {
    }

    record PaymentSucceeded(UUID orderId, UUID paymentId, Money amount, Instant paidAt) {
    }

    record PaymentFailed(UUID orderId, UUID paymentId, Payment.FailureReason reason) {
    }

    record RefundInitiated(UUID orderId, UUID paymentId, UUID refundId, Money amount) {
    }

    record RefundCompleted(UUID orderId, UUID paymentId, UUID refundId, Money amount, Instant completedAt) {
    }

    record RefundFailed(UUID orderId, UUID paymentId, UUID refundId, String reason) {
    }

    private final Outbox outbox;

    PaymentEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    /** Announces the current status, whether it is new or a reply to a repeated command. */
    void announce(Payment payment) {
        switch (payment.status()) {
            // The reply follows as soon as the provider has answered.
            case REQUESTED -> { }
            case OPEN -> publish(payment, payment.id(), "PaymentInitiated", new PaymentInitiated(payment.orderId(),
                    payment.id(), payment.provider(), payment.amount()));
            case SUCCEEDED -> publish(payment, payment.id(), "PaymentSucceeded", new PaymentSucceeded(
                    payment.orderId(), payment.id(), payment.amount(), payment.paidAt()));
            case FAILED -> publish(payment, payment.id(), "PaymentFailed", new PaymentFailed(payment.orderId(),
                    payment.amount() == null ? null : payment.id(), payment.failureReason()));
        }
    }

    void announce(Payment payment, Refund refund) {
        Money amount = new Money(refund.amountMinor(), payment.amount().currency());
        switch (refund.status()) {
            case REQUESTED -> { }
            case INITIATED -> publish(payment, refund.id(), "RefundInitiated",
                    new RefundInitiated(payment.orderId(), payment.id(), refund.id(), amount));
            case COMPLETED -> publish(payment, refund.id(), "RefundCompleted",
                    new RefundCompleted(payment.orderId(), payment.id(), refund.id(), amount, Instant.now()));
            case FAILED -> publish(payment, refund.id(), "RefundFailed",
                    new RefundFailed(payment.orderId(), payment.id(), refund.id(), refund.failureReason()));
        }
    }

    private void publish(Payment payment, UUID aggregateId, String type, Object payload) {
        outbox.publish(TOPIC, payment.orderId(), aggregateId, type, 1, payload);
    }
}
