package com.veyra.payment.payment;

import java.util.UUID;

/**
 * @param providerKey      the idempotency key for the provider
 * @param providerRefundId null until the provider has accepted it
 */
public record Refund(UUID id, UUID paymentId, long amountMinor, Status status, UUID providerKey,
        String providerRefundId, String failureReason, int attempts) {

    public enum Status { REQUESTED, INITIATED, COMPLETED, FAILED }
}
