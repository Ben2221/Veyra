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

    public enum Step { RESERVING, AWAITING_PAYMENT, RELEASING, DONE }

    @Id
    private UUID orderId;
    @Enumerated(EnumType.STRING)
    private Step step;
    private UUID reservationId;
    private UUID warehouseId;
    @Column(updatable = false)
    private UUID correlationId;
    private Instant deadlineAt;
    private int attempts;
    private boolean needsAttention;
    @Version
    private Long version;

    protected OrderSaga() {
    }

    public OrderSaga(UUID orderId, UUID correlationId, Instant deadline) {
        this.orderId = orderId;
        this.correlationId = correlationId;
        await(Step.RESERVING, deadline);
    }

    /** Begins a step. The first attempt has been made. */
    public final void await(Step newStep, Instant deadline) {
        this.step = newStep;
        this.deadlineAt = deadline;
        this.attempts = 1;
        this.needsAttention = false;
    }

    public void holdsReservation(UUID newReservationId, UUID newWarehouseId) {
        this.reservationId = newReservationId;
        this.warehouseId = newWarehouseId;
    }

    public void attemptAgain(Instant deadline) {
        this.attempts++;
        this.deadlineAt = deadline;
    }

    /** Stops the retries. A late reply still continues the process and removes the flag. */
    public void giveUp() {
        this.needsAttention = true;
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
