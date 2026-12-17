package com.veyra.fulfillment.warehouse;

import com.veyra.fulfillment.Address;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * A place that stores and ships goods.
 *
 * @param priority      a lower number is preferred
 * @param dailyCapacity how many orders it can ship in a day
 * @param openOrders    orders that have not left yet, as last announced to other services
 * @param version       must be sent back with a change, so that two people cannot overwrite each other
 */
public record Warehouse(UUID id, String code, String name, Address address, boolean active, int priority,
        int dailyCapacity, int openOrders, long version) {

    static Warehouse from(ResultSet row, int number) throws SQLException {
        return new Warehouse(row.getObject("id", UUID.class), row.getString("code"), row.getString("name"),
                Address.from(row), row.getBoolean("active"), row.getInt("priority"), row.getInt("daily_capacity"),
                row.getInt("open_orders"), row.getLong("version"));
    }
}
