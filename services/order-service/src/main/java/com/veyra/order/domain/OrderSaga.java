package com.veyra.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * What the process is waiting for, and until when. The order's status is what the customer sees;
 * this is how the service gets there. Changed only while the order's row is locked.
 */
@Entity
@Table(name = "order_sagas")
public class OrderSaga {

    /** Each step except AWAITING_PAYMENT and FULFILLING, which wait for people, waits for the reply to one command. */
    public enum Step {
        RESERVING, INITIATING_PAYMENT, AWAITING_PAYMENT, CLOSING_PAYMENT, COMMITTING, FULFILLING,
        CANCELLING_FULFILLMENT, RELEASING, REFUNDING, DONE
    }

    public enum RefundReason { ORDER_CANCELLED, STOCK_UNAVAILABLE, ADMIN_REQUEST }

    @Id
    private UUID orderId;
    @Enumerated(EnumType.STRING)
    private Step step;
    private UUID reservationId;
    private UUID warehouseId;
    private UUID paymentId;
    private Instant payBefore;
    private UUID refundId;
    @Enumerated(EnumType.STRING)
    private RefundReason refundReason;
    @Column(updatable = false)
    private UUID correlationId;
    private Instant deadlineAt;
    private int attempts;
    private boolean needsAttention;
    @Version
    private Long version;

    protected OrderSaga() {
    }

    public OrderSaga(UUID orderId, UUID correlationId) {
        this.orderId = orderId;
        this.correlationId = correlationId;
    }

    /** Begins a step. The first attempt has been made. */
    public void await(Step newStep, Instant deadline) {
        this.step = newStep;
        this.deadlineAt = deadline;
        this.attempts = 1;
        this.needsAttention = false;
    }

    public void holdsReservation(UUID newReservationId, UUID newWarehouseId) {
        this.reservationId = newReservationId;
        this.warehouseId = newWarehouseId;
    }

    public void expectsPaymentBefore(Instant time) {
        this.payBefore = time;
    }

    public void hasPayment(UUID newPaymentId) {
        this.paymentId = newPaymentId;
    }

    /** The ID stays the same for every attempt, so the money is returned once. */
    public void owesRefund(UUID newRefundId, RefundReason reason) {
        this.refundId = newRefundId;
        this.refundReason = reason;
    }

    public void attemptAgain(Instant deadline) {
        this.attempts++;
        this.deadlineAt = deadline;
    }

    /** Asks for an operator. A late reply still continues the process and removes the flag. */
    public void callForAttention() {
        this.needsAttention = true;
    }

    /** Stops the retries as well. */
    public void giveUp() {
        callForAttention();
        this.deadlineAt = null;
    }

    public void finish() {
        await(Step.DONE, null);
    }

    public boolean isOverdue(Instant now) {
        return deadlineAt != null && !deadlineAt.isAfter(now);
    }

    public Step getStep() {
        return step;
    }

    public UUID getReservationId() {
        return reservationId;
    }

    public UUID getWarehouseId() {
        return warehouseId;
    }

    public UUID getPaymentId() {
        return paymentId;
    }

    public Instant getPayBefore() {
        return payBefore;
    }

    public UUID getRefundId() {
        return refundId;
    }

    public RefundReason getRefundReason() {
        return refundReason;
    }

    public UUID getCorrelationId() {
        return correlationId;
    }

    public int getAttempts() {
        return attempts;
    }

    public boolean needsAttention() {
        return needsAttention;
    }
}
