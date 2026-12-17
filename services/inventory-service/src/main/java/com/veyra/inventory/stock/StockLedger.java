package com.veyra.inventory.stock;

import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Outbox;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The only code that changes stock quantities. Every change also writes the movement that explains
 * it and announces the new level.
 */
@Repository
public class StockLedger {

    /** Contract: contracts/messages/inventory. Consumers keep the level with the highest version. */
    record StockLevelChanged(UUID stockItemId, String sku, UUID warehouseId, int onHand, int reserved, int available,
            long stockVersion) {
    }

    private final JdbcClient jdbc;
    private final Outbox outbox;

    StockLedger(JdbcClient jdbc, Outbox outbox) {
        this.jdbc = jdbc;
        this.outbox = outbox;
    }

    /**
     * Changes both quantities, but only if no reserved unit would lose its stock.
     *
     * <p>The check and the write are one statement. A concurrent statement for the same row
     * waits for this transaction and then checks its condition against the new quantities,
     * so two buyers can never both get the last unit.
     *
     * @return the new level, or empty if the item is missing or has too little stock
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<StockLevel> change(UUID warehouseId, String sku, int onHandDelta, int reservedDelta,
            Movement movement) {
        Optional<StockLevel> changed = jdbc.sql("""
                update stock_items
                   set on_hand = on_hand + :onHandDelta,
                       reserved = reserved + :reservedDelta,
                       version = version + 1,
                       updated_at = now()
                 where warehouse_id = :warehouseId
                   and sku = :sku
                   and on_hand + :onHandDelta >= reserved + :reservedDelta
                   and reserved + :reservedDelta >= 0
                returning id, warehouse_id, sku, on_hand, reserved, version
                """)
                .param("onHandDelta", onHandDelta)
                .param("reservedDelta", reservedDelta)
                .param("warehouseId", warehouseId)
                .param("sku", sku)
                .query(StockLevel::from).optional();
        changed.ifPresent(level -> {
            record(level, onHandDelta, reservedDelta, movement);
            outbox.publish("veyra.inventory.stock.events", level.sku(), level.id(), "StockLevelChanged", 1,
                    new StockLevelChanged(level.id(), level.sku(), level.warehouseId(), level.onHand(),
                            level.reserved(), level.available(), level.version()));
        });
        return changed;
    }

    private void record(StockLevel level, int onHandDelta, int reservedDelta, Movement movement) {
        jdbc.sql("""
                insert into stock_movements
                    (id, stock_item_id, type, on_hand_delta, reserved_delta, reference_id, actor_id, reason)
                values (:id, :stockItemId, :type, :onHandDelta, :reservedDelta, :referenceId, :actorId, :reason)
                """)
                .param("id", Ids.next())
                .param("stockItemId", level.id())
                .param("type", movement.type().name())
                .param("onHandDelta", onHandDelta)
                .param("reservedDelta", reservedDelta)
                .param("referenceId", movement.referenceId())
                .param("actorId", movement.actorId())
                .param("reason", movement.reason())
                .update();
    }

    /** Makes sure the item exists, with no stock if it is new. */
    @Transactional(propagation = Propagation.MANDATORY)
    void ensureItem(UUID warehouseId, String sku) {
        jdbc.sql("""
                insert into stock_items (id, warehouse_id, sku, on_hand, reserved, version)
                values (:id, :warehouseId, :sku, 0, 0, 0)
                on conflict (warehouse_id, sku) do nothing
                """)
                .param("id", Ids.next()).param("warehouseId", warehouseId).param("sku", sku)
                .update();
    }
}
