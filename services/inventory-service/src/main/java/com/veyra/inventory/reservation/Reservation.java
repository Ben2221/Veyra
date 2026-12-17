package com.veyra.inventory.reservation;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Stock set aside for one order at one warehouse.
 *
 * @param warehouseId null, like {@code expiresAt}, only if the order was released before it was reserved
 * @param correlationId the flow of the order, or null if the reservation is older than messaging
 * @param lines       sorted by SKU
 */
public record Reservation(UUID id, UUID orderId, UUID warehouseId, Status status, Instant expiresAt,
        UUID correlationId, List<Line> lines) {

    public enum Status { HELD, COMMITTED, EXPIRED, RELEASED, FULFILLED }

    public record Line(String sku, int quantity) {

        public Line {
            if (quantity < 1) {
                throw new IllegalArgumentException("Quantity must be positive: " + sku);
            }
        }
    }

    Reservation committedAt(UUID warehouse) {
        return new Reservation(id, orderId, warehouse, Status.COMMITTED, expiresAt, correlationId, lines);
    }
}
