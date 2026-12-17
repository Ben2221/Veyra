package com.veyra.inventory.stock;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;

/** While in transit, the units belong to no warehouse and cannot be sold. */
record Transfer(UUID id, String sku, UUID sourceWarehouseId, UUID targetWarehouseId, int quantity, Status status,
        Instant dispatchedAt, Instant receivedAt) {

    enum Status { IN_TRANSIT, RECEIVED }

    static Transfer from(ResultSet row, int number) throws SQLException {
        OffsetDateTime receivedAt = row.getObject("received_at", OffsetDateTime.class);
        return new Transfer(row.getObject("id", UUID.class), row.getString("sku"),
                row.getObject("source_warehouse_id", UUID.class), row.getObject("target_warehouse_id", UUID.class),
                row.getInt("quantity"), Status.valueOf(row.getString("status")),
                row.getObject("dispatched_at", OffsetDateTime.class).toInstant(),
                receivedAt == null ? null : receivedAt.toInstant());
    }
}
