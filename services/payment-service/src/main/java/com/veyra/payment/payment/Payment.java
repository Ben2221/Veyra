package com.veyra.payment.payment;

import com.veyra.payment.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * The one payment of an order.
 *
 * @param amount            null, like {@code customerId}, only if it was cancelled before it was requested
 * @param providerPaymentId null until the provider has created it
 * @param cancelReason      set while the provider is being asked to cancel
 */
public record Payment(UUID id, UUID orderId, UUID customerId, Money amount, Status status, String provider,
        String providerPaymentId, String clientSecret, String checkoutUrl, Instant payBefore,
        CancelReason cancelReason, FailureReason failureReason, Instant paidAt, UUID correlationId, int attempts,
        Instant createdAt) {

    public enum Status { REQUESTED, OPEN, SUCCEEDED, FAILED }

    public enum CancelReason {

        EXPIRED(FailureReason.EXPIRED), ORDER_CANCELLED(FailureReason.CANCELLED);

        final FailureReason failure;

        CancelReason(FailureReason failure) {
            this.failure = failure;
        }
    }

    public enum FailureReason { ATTEMPTS_EXHAUSTED, EXPIRED, CANCELLED, PROVIDER_REJECTED }

    boolean isFinal() {
        return status == Status.SUCCEEDED || status == Status.FAILED;
    }
}
