package com.veyra.catalog.product;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * A copy of Inventory's stock levels, usually a moment old. It only informs the customer:
 * Inventory alone decides whether an order gets its stock.
 */
@Repository
class Availability {

    private final JdbcClient jdbc;
    private final ApplicationEventPublisher events;

    Availability(JdbcClient jdbc, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.events = events;
    }

    /** @return a status for every given SKU */
    Map<String, StockStatus> of(Collection<String> skus) {
        Map<String, StockStatus> statuses = new HashMap<>();
        skus.forEach(sku -> statuses.put(sku, StockStatus.OUT_OF_STOCK));
        if (!skus.isEmpty()) {
            // The largest warehouse counts, not the sum, because an order is not split between warehouses.
            jdbc.sql("select sku, max(available) as available from availability_ref where sku in (:skus) group by sku")
                    .param("skus", skus)
                    .query(row -> {
                        statuses.put(row.getString("sku"), StockStatus.of(row.getInt("available")));
                    });
        }
        return statuses;
    }

    /** Ignores a level that is not newer than the known one. */
    @Transactional
    void update(UUID warehouseId, String sku, int available, long stockVersion) {
        StockStatus before = of(List.of(sku)).get(sku);
        jdbc.sql("""
                insert into availability_ref (warehouse_id, sku, available, stock_version)
                values (:warehouseId, :sku, :available, :stockVersion)
                on conflict (warehouse_id, sku) do update
                    set available = excluded.available, stock_version = excluded.stock_version, updated_at = now()
                    where availability_ref.stock_version < excluded.stock_version
                """)
                .param("warehouseId", warehouseId).param("sku", sku)
                .param("available", available).param("stockVersion", stockVersion)
                .update();
        if (of(List.of(sku)).get(sku) != before) {
            // Cached products contain the status.
            jdbc.sql("select product_id from product_variants where sku = :sku").param("sku", sku)
                    .query(UUID.class).optional()
                    .ifPresent(productId -> events.publishEvent(new ProductChanged(productId)));
        }
    }
}
