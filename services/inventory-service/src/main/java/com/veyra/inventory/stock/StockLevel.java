package com.veyra.inventory.stock;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/** Stock of one SKU at one warehouse. Only {@code available} units can be promised to an order. */
public record StockLevel(UUID id, UUID warehouseId, String sku, int onHand, int reserved, int available,
        long version) {

    static StockLevel from(ResultSet row, int number) throws SQLException {
        int onHand = row.getInt("on_hand");
        int reserved = row.getInt("reserved");
        return new StockLevel(row.getObject("id", UUID.class), row.getObject("warehouse_id", UUID.class),
                row.getString("sku"), onHand, reserved, onHand - reserved, row.getLong("version"));
    }
}
