package com.veyra.fulfillment.order;

import com.veyra.fulfillment.Address;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The work of sending one order from one warehouse.
 *
 * @param warehouseId null, like {@code orderNumber}, {@code recipient} and {@code address}, only if the
 *                    order was cancelled before its request arrived
 * @param shipment    null until the goods have left
 */
record FulfillmentOrder(UUID id, UUID orderId, String orderNumber, UUID warehouseId, Status status, String recipient,
        Address address, List<Line> lines, Shipment shipment, UUID correlationId, Instant createdAt,
        Instant startedAt, Instant packedAt) {

    enum Status { ASSIGNED, PICKING, PACKED, SHIPPED, DELIVERED, CANCELLED }

    record Line(String sku, int quantity) {
    }

    /** @param deliveredAt null until somebody confirms the delivery */
    record Shipment(UUID id, String carrier, String trackingNumber, Instant shippedAt, Instant deliveredAt) {
    }
}
