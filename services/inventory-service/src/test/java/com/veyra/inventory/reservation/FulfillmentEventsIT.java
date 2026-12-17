package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.veyra.inventory.InventoryTest;
import com.veyra.inventory.reservation.Reservation.Line;
import com.veyra.test.TestKafka;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Plays the Fulfillment Service's part on Kafka. */
class FulfillmentEventsIT extends InventoryTest {

    private static final String SHIPMENTS = "veyra.fulfillment.events";
    private static final String WAREHOUSES = "veyra.fulfillment.warehouse.events";

    @Autowired
    ReservationService service;

    private final UUID order = UUID.randomUUID();

    @Test
    void aShipmentLeavesTheStock() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        service.reserve(order, List.of(new Line(sku, 2)));
        service.commit(order);

        // Other news of the same topic do not matter here.
        send(SHIPMENTS, order, "FulfillmentStarted", "{}");
        shipped();
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertStock(warehouse, sku, 3, 0));
        // Fulfillment can tell it again, with a new event ID.
        UUID repeated = shipped();
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.sql("select exists (select 1 from processed_messages where event_id = :id)")
                        .param("id", repeated).query(Boolean.class).single());
        assertStock(warehouse, sku, 3, 0);
    }

    @Test
    void aShipmentWithoutCommittedStockIsADeadLetter() {
        shipped();
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(SHIPMENTS + ".inventory.dlt", order).size() == 1);
    }

    /** A new warehouse can hold stock, and one that closes gets no more orders. */
    @Test
    void followsTheWarehousesOfFulfillment() {
        UUID id = UUID.randomUUID();
        warehouseUpdated(id, true, 0, 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> describe(id).equals("true 0 1"));
        String sku = stock(id, newSku(), 5);
        assertThat(service.reserve(UUID.randomUUID(), List.of(new Line(sku, 1))))
                .isInstanceOf(ReserveResult.Reserved.class);

        warehouseUpdated(id, false, 7, 3);
        await().atMost(Duration.ofSeconds(30)).until(() -> describe(id).equals("false 7 3"));
        // An outdated event, for example from a replay.
        warehouseUpdated(id, true, 1, 2);
        UUID marker = UUID.randomUUID();
        warehouseUpdated(marker, true, 0, 1);
        await().atMost(Duration.ofSeconds(30)).until(() -> describe(marker).equals("true 0 1"));
        assertThat(describe(id)).isEqualTo("false 7 3");
        assertThat(service.reserve(UUID.randomUUID(), List.of(new Line(sku, 1))))
                .isInstanceOf(ReserveResult.Rejected.class);
    }

    private UUID shipped() {
        return send(SHIPMENTS, order, "ShipmentCreated", """
                {"orderId": "%s", "fulfillmentId": "%s", "shipmentId": "%s", "warehouseId": "%s",
                 "carrier": "Sample Carrier", "trackingNumber": "T-1", "shippedAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
    }

    private static void warehouseUpdated(UUID id, boolean active, int openOrders, int version) {
        send(WAREHOUSES, id, "WarehouseUpdated", """
                {"warehouseId": "%s", "code": "%s", "name": "Test", "active": %s, "priority": 1,
                 "dailyCapacity": 100, "openOrders": %d, "version": %d}
                """.formatted(id, id, active, openOrders, version));
    }

    private String describe(UUID warehouse) {
        return jdbc.sql("""
                select active::text || ' ' || open_orders || ' ' || version from warehouses_ref where id = :id
                """).param("id", warehouse).query(String.class).optional().orElse("");
    }

    private static UUID send(String topic, UUID key, String type, String payload) {
        UUID eventId = UUID.randomUUID();
        TestKafka.send(topic, key, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": %s}
                """.formatted(eventId, type, key, UUID.randomUUID(), payload));
        return eventId;
    }
}
