package com.veyra.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import com.veyra.platform.Ids;
import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base of the integration tests. Includes the development seed, so that its script is tested.
 * Each test uses its own SKUs and warehouses. The expiry job is idle; tests call it themselves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed",
        "spring.datasource.hikari.maximum-pool-size=40",
        "veyra.inventory.expiry-interval=PT1H",
        "veyra.outbox.interval=50ms",
        "veyra.messaging.retry-interval=10ms"})
public abstract class InventoryTest {

    @Autowired
    protected JdbcClient jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
    }

    /** Whatever a test did, the ledger must still explain every quantity. */
    @AfterEach
    void ledgerMatchesStock() {
        assertThat(jdbc.sql("""
                select i.sku from stock_items i left join stock_movements m on m.stock_item_id = i.id
                group by i.id
                having i.on_hand <> coalesce(sum(m.on_hand_delta), 0)
                    or i.reserved <> coalesce(sum(m.reserved_delta), 0)
                """).query(String.class).list()).isEmpty();
    }

    protected UUID warehouse(int priority, int dailyCapacity, int openOrders) {
        UUID id = Ids.next();
        jdbc.sql("""
                insert into warehouses_ref (id, code, name, active, priority, daily_capacity, open_orders, version)
                values (:id, :code, 'Test', true, :priority, :capacity, :open, 0)
                """)
                .param("id", id).param("code", id.toString()).param("priority", priority)
                .param("capacity", dailyCapacity).param("open", openOrders).update();
        return id;
    }

    protected UUID warehouse() {
        return warehouse(1, 100, 0);
    }

    protected String stock(UUID warehouse, String sku, int onHand) {
        UUID id = Ids.next();
        jdbc.sql("""
                insert into stock_items (id, warehouse_id, sku, on_hand, reserved, version)
                values (:id, :warehouse, :sku, :onHand, 0, 0)
                """)
                .param("id", id).param("warehouse", warehouse).param("sku", sku).param("onHand", onHand).update();
        jdbc.sql("""
                insert into stock_movements (id, stock_item_id, type, on_hand_delta, reserved_delta, reference_id)
                values (:id, :id, 'ADJUSTMENT', :onHand, 0, :id)
                """).param("id", id).param("onHand", onHand).update();
        return sku;
    }

    protected static String newSku() {
        return "TEST-" + UUID.randomUUID().toString().toUpperCase(java.util.Locale.ROOT);
    }

    protected void assertStock(UUID warehouse, String sku, int onHand, int reserved) {
        assertThat(jdbc.sql("""
                select on_hand || ' on hand, ' || reserved || ' reserved' from stock_items
                where warehouse_id = :warehouse and sku = :sku
                """).param("warehouse", warehouse).param("sku", sku).query(String.class).single())
                .isEqualTo(onHand + " on hand, " + reserved + " reserved");
    }
}
