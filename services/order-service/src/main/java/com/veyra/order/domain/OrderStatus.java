package com.veyra.order.domain;

import java.util.EnumSet;
import java.util.Set;

/** The state machine of docs/order-lifecycle.md. A test compares the two. */
public enum OrderStatus {

    PENDING, INVENTORY_RESERVED, PAYMENT_PENDING, CONFIRMED, PROCESSING, SHIPPED, DELIVERED,
    CANCELLATION_PENDING, CANCELLED, FAILED, REFUND_PENDING, REFUNDED;

    public boolean canBecome(OrderStatus next) {
        return successors().contains(next);
    }

    Set<OrderStatus> successors() {
        return switch (this) {
            case PENDING -> EnumSet.of(INVENTORY_RESERVED, FAILED, CANCELLATION_PENDING);
            case INVENTORY_RESERVED -> EnumSet.of(PAYMENT_PENDING, FAILED, CANCELLATION_PENDING);
            case PAYMENT_PENDING -> EnumSet.of(CONFIRMED, FAILED, REFUND_PENDING, CANCELLATION_PENDING);
            case CONFIRMED -> EnumSet.of(PROCESSING, CANCELLATION_PENDING);
            case PROCESSING -> EnumSet.of(SHIPPED, CANCELLATION_PENDING);
            case SHIPPED -> EnumSet.of(DELIVERED);
            case DELIVERED -> EnumSet.of(REFUND_PENDING);
            case CANCELLATION_PENDING -> EnumSet.of(CANCELLED, REFUND_PENDING, SHIPPED);
            case REFUND_PENDING -> EnumSet.of(REFUNDED);
            case CANCELLED, FAILED, REFUNDED -> EnumSet.noneOf(OrderStatus.class);
        };
    }
}
