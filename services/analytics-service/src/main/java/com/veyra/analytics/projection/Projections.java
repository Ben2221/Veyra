package com.veyra.analytics.projection;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Writes what other services announced. Events of different topics arrive in any order and more
 * than once, so every statement has the same result whenever and however often it runs: facts
 * about an order are kept as they were first told, and states carry a version. See
 * docs/adr/0013-analytics-stores-facts.md.
 */
@Repository
class Projections {

    record Variant(String sku) {
    }

    record Line(String sku, String productName, int quantity, Money unitPrice) {
    }

    private final JdbcClient jdbc;

    Projections(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds facts to the row of an order, which may not exist yet.
     *
     * @param facts column names, which must come from this package, and their values
     */
    void recordOrder(UUID orderId, Map<String, Object> facts) {
        List<String> columns = List.copyOf(facts.keySet());
        jdbc.sql("insert into order_facts (order_id, " + String.join(", ", columns) + ") values (:orderId, "
                        + columns.stream().map(column -> ":" + column).collect(Collectors.joining(", "))
                        + ") on conflict (order_id) do update set "
                        + columns.stream().map(column -> column + " = coalesce(order_facts." + column + ", excluded."
                                + column + ")").collect(Collectors.joining(", ")))
                .param("orderId", orderId).params(sqlValues(facts)).update();
    }

    void recordLines(UUID orderId, List<Line> lines) {
        for (Line line : lines) {
            jdbc.sql("""
                    insert into order_line_facts (order_id, sku, product_name, quantity, unit_price_minor)
                    values (:orderId, :sku, :productName, :quantity, :unitPrice)
                    on conflict do nothing
                    """)
                    .param("orderId", orderId).param("sku", line.sku()).param("productName", line.productName())
                    .param("quantity", line.quantity()).param("unitPrice", line.unitPrice().amountMinor()).update();
        }
    }

    /** Demand that could not be met. */
    void recordShortage(UUID orderId, List<String> skus, Instant occurredAt) {
        for (String sku : skus) {
            jdbc.sql("""
                    insert into shortages (order_id, sku, occurred_at) values (:orderId, :sku, :occurredAt)
                    on conflict do nothing
                    """)
                    .param("orderId", orderId).param("sku", sku)
                    .param("occurredAt", occurredAt.atOffset(ZoneOffset.UTC)).update();
        }
    }

    void recordStock(UUID warehouseId, String sku, int onHand, int reserved, long version) {
        jdbc.sql("""
                insert into stock_levels (warehouse_id, sku, on_hand, reserved, version)
                values (:warehouseId, :sku, :onHand, :reserved, :version)
                on conflict (warehouse_id, sku) do update
                   set on_hand = excluded.on_hand, reserved = excluded.reserved, version = excluded.version
                 where stock_levels.version < excluded.version
                """)
                .param("warehouseId", warehouseId).param("sku", sku).param("onHand", onHand)
                .param("reserved", reserved).param("version", version).update();
    }

    void recordWarehouse(UUID id, String code, String name, boolean active, int dailyCapacity, int openOrders,
            long version) {
        jdbc.sql("""
                insert into warehouse_ref (id, code, name, active, daily_capacity, open_orders, version)
                values (:id, :code, :name, :active, :dailyCapacity, :openOrders, :version)
                on conflict (id) do update
                   set code = excluded.code, name = excluded.name, active = excluded.active,
                       daily_capacity = excluded.daily_capacity, open_orders = excluded.open_orders,
                       version = excluded.version
                 where warehouse_ref.version < excluded.version
                """)
                .param("id", id).param("code", code).param("name", name).param("active", active)
                .param("dailyCapacity", dailyCapacity).param("openOrders", openOrders).param("version", version)
                .update();
    }

    /** A variant that was removed from a product keeps its row, because old orders still refer to it. */
    void recordProduct(UUID productId, String name, String status, long version, List<Variant> variants) {
        for (Variant variant : variants) {
            jdbc.sql("""
                    insert into product_ref (sku, product_id, name, status, version)
                    values (:sku, :productId, :name, :status, :version)
                    on conflict (sku) do update
                       set product_id = excluded.product_id, name = excluded.name, status = excluded.status,
                           version = excluded.version
                     where product_ref.version < excluded.version
                    """)
                    .param("sku", variant.sku()).param("productId", productId).param("name", name)
                    .param("status", status).param("version", version).update();
        }
    }

    /** The driver does not accept an Instant. */
    private static Map<String, Object> sqlValues(Map<String, Object> facts) {
        return facts.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                fact -> fact.getValue() instanceof Instant time ? time.atOffset(ZoneOffset.UTC) : fact.getValue()));
    }
}
