package com.veyra.inventory.stock;

import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class StockQueries {

    record RecordedAdjustment(UUID warehouseId, String sku, int quantityDelta, String reason) {
    }

    private final JdbcClient jdbc;

    StockQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<StockLevel> findBySku(String sku) {
        return jdbc.sql("select * from stock_items where sku = :sku order by warehouse_id")
                .param("sku", sku).query(StockLevel::from).list();
    }

    Optional<StockLevel> find(UUID warehouseId, String sku) {
        return jdbc.sql("select * from stock_items where warehouse_id = :warehouseId and sku = :sku")
                .param("warehouseId", warehouseId).param("sku", sku).query(StockLevel::from).optional();
    }

    @Transactional(readOnly = true)
    PageResponse<StockLevel> findByWarehouse(UUID warehouseId, int page, int size) {
        requireWarehouse(warehouseId);
        long total = jdbc.sql("select count(*) from stock_items where warehouse_id = :warehouseId")
                .param("warehouseId", warehouseId).query(Long.class).single();
        List<StockLevel> items = jdbc.sql("""
                select * from stock_items where warehouse_id = :warehouseId
                order by sku limit :limit offset :offset
                """)
                .param("warehouseId", warehouseId).param("limit", size).param("offset", (long) page * size)
                .query(StockLevel::from).list();
        return PageResponse.of(items, page, size, total);
    }

    Optional<RecordedAdjustment> findAdjustment(UUID id) {
        return jdbc.sql("""
                select i.warehouse_id, i.sku, m.on_hand_delta, m.reason
                from stock_movements m join stock_items i on i.id = m.stock_item_id
                where m.reference_id = :id and m.type = 'ADJUSTMENT'
                """)
                .param("id", id)
                .query((row, number) -> new RecordedAdjustment(row.getObject("warehouse_id", UUID.class),
                        row.getString("sku"), row.getInt("on_hand_delta"), row.getString("reason")))
                .optional();
    }

    void requireWarehouse(UUID id) {
        if (!jdbc.sql("select exists (select 1 from warehouses_ref where id = :id)")
                .param("id", id).query(Boolean.class).single()) {
            throw ApiException.notFound("The warehouse");
        }
    }
}
