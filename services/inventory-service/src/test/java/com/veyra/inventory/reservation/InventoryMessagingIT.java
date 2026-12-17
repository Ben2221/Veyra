package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.veyra.inventory.InventoryTest;
import com.veyra.test.TestKafka;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Plays the Order Service's part on Kafka. */
class InventoryMessagingIT extends InventoryTest {

    private static final String COMMANDS = "veyra.inventory.commands";
    private static final String EVENTS = "veyra.inventory.events";
    private static final String STOCK_EVENTS = "veyra.inventory.stock.events";

    @Autowired
    ReservationService service;

    private final UUID order = UUID.randomUUID();
    private final UUID correlation = UUID.randomUUID();

    @Test
    void reservesAndReleases() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);

        UUID command = UUID.randomUUID();
        reserve(command, sku, 2);
        // Kafka may deliver the same message again. It gets neither a second effect nor a second reply.
        reserve(command, sku, 2);
        JsonPath reserved = awaitEvents("InventoryReserved").getFirst();
        assertThat(reserved.getString("payload.warehouseId")).isEqualTo(warehouse.toString());
        assertThat(reserved.getString("payload.lines[0].sku")).isEqualTo(sku);
        assertThat(reserved.getInt("payload.lines[0].quantity")).isEqualTo(2);
        assertThat(reserved.getString("payload.expiresAt")).endsWith("Z");
        assertThat(reserved.getString("correlationId")).isEqualTo(correlation.toString());
        assertThat(reserved.getString("causationId")).isEqualTo(command.toString());
        assertStock(warehouse, sku, 5, 2);

        release("ORDER_CANCELLED");
        JsonPath released = awaitEvents("InventoryReserved", "InventoryReleased").getLast();
        assertThat(released.getString("payload.reservationId"))
                .isEqualTo(reserved.getString("payload.reservationId"));
        assertThat(released.getString("payload.reason")).isEqualTo("ORDER_CANCELLED");
        assertStock(warehouse, sku, 5, 0);
    }

    /** The Order Service asks again, with a new event ID, if it got no reply. */
    @Test
    void answersARepeatedCommandWithTheSameReservation() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        reserve(UUID.randomUUID(), sku, 2);
        reserve(UUID.randomUUID(), sku, 2);

        List<JsonPath> replies = awaitEvents("InventoryReserved", "InventoryReserved");
        assertThat(replies.getFirst().getString("payload.reservationId"))
                .isEqualTo(replies.getLast().getString("payload.reservationId"));
        assertStock(warehouse, sku, 5, 2);
    }

    @Test
    void repliesThatThereIsNoStock() {
        String sku = stock(warehouse(), newSku(), 1);
        reserve(UUID.randomUUID(), sku, 2);

        JsonPath reply = awaitEvents("InventoryReservationFailed").getFirst();
        assertThat(reply.getString("payload.reason")).isEqualTo("INSUFFICIENT_STOCK");
        assertThat(reply.<String>getList("payload.unavailableSkus")).containsExactly(sku);
    }

    @Test
    void refusesAReservationAfterItsRelease() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        release("ORDER_CANCELLED");
        reserve(UUID.randomUUID(), sku, 1);

        List<JsonPath> replies = awaitEvents("InventoryReleased", "InventoryReservationFailed");
        assertThat(replies.getFirst().getString("payload.reservationId")).isNull();
        assertThat(replies.getLast().getString("payload.reason")).isEqualTo("ORDER_ALREADY_RELEASED");
        assertStock(warehouse, sku, 5, 0);
    }

    @Test
    void commitsAfterPayment() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        reserve(UUID.randomUUID(), sku, 1);
        String reservation = awaitEvents("InventoryReserved").getFirst().getString("payload.reservationId");

        send(UUID.randomUUID(), "CommitReservation", """
                {"orderId": "%s", "reservationId": "%s"}
                """.formatted(order, reservation));
        JsonPath committed = awaitEvents("InventoryReserved", "InventoryCommitted").getLast();
        assertThat(committed.getString("payload.reservationId")).isEqualTo(reservation);
        assertThat(committed.getString("payload.warehouseId")).isEqualTo(warehouse.toString());
    }

    @Test
    void announcesAnExpiredHoldInTheFlowOfItsOrder() {
        String sku = stock(warehouse(), newSku(), 5);
        reserve(UUID.randomUUID(), sku, 1);
        awaitEvents("InventoryReserved");
        jdbc.sql("update reservations set expires_at = now() - interval '1 second' where order_id = :order")
                .param("order", order).update();

        while (service.expireNext()) {
            // Each call expires one.
        }

        JsonPath released = awaitEvents("InventoryReserved", "InventoryReleased").getLast();
        assertThat(released.getString("payload.reason")).isEqualTo("EXPIRED");
        assertThat(released.getString("correlationId")).isEqualTo(correlation.toString());
        assertThat(released.getString("causationId")).isNull();
    }

    @Test
    void movesCommandsItCannotCarryOutToTheDeadLetterTopic() {
        reserve(UUID.randomUUID(), "SKU", 0);
        send(UUID.randomUUID(), "BurnInventory", "{}");
        // Nothing was reserved for this order.
        send(UUID.randomUUID(), "CommitReservation", """
                {"orderId": "%s", "reservationId": "%s"}
                """.formatted(order, UUID.randomUUID()));

        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(COMMANDS + ".inventory.dlt", order).size() == 3);
        assertThat(TestKafka.values(EVENTS, order)).isEmpty();
    }

    @Test
    void announcesEveryStockLevel() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        reserve(UUID.randomUUID(), sku, 2);
        release("PAYMENT_FAILED");
        awaitEvents("InventoryReserved", "InventoryReleased");

        List<JsonPath> levels = awaitStockEvents(sku, 2);
        assertThat(levels).extracting(level -> level.getInt("payload.available")).containsExactly(3, 5);
        assertThat(levels).extracting(level -> level.getInt("payload.stockVersion")).containsExactly(1, 2);
        assertThat(levels.getFirst().getString("payload.warehouseId")).isEqualTo(warehouse.toString());
    }

    @Test
    void announcesTheSampleStock() {
        List<JsonPath> levels = awaitStockEvents("DUVET-LINEN-KING", 2);
        assertThat(levels).extracting(level -> level.getInt("payload.available")).containsExactlyInAnyOrder(10, 9);
    }

    private void reserve(UUID eventId, String sku, int quantity) {
        send(eventId, "ReserveInventory", """
                {"orderId": "%s", "lines": [{"sku": "%s", "quantity": %d}]}
                """.formatted(order, sku, quantity));
    }

    private void release(String reason) {
        send(UUID.randomUUID(), "ReleaseInventory", """
                {"orderId": "%s", "reason": "%s"}
                """.formatted(order, reason));
    }

    private void send(UUID eventId, String type, String payload) {
        TestKafka.send(COMMANDS, order, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": %s}
                """.formatted(eventId, type, order, correlation, payload));
    }

    /** Waits until exactly these events were sent about the order, and returns them. */
    private List<JsonPath> awaitEvents(String... types) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(events(EVENTS, order)).extracting(event -> event.getString("eventType"))
                        .containsExactly(types));
        return events(EVENTS, order);
    }

    private static List<JsonPath> awaitStockEvents(String sku, int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> events(STOCK_EVENTS, sku).size() == count);
        return events(STOCK_EVENTS, sku);
    }

    private static List<JsonPath> events(String topic, Object key) {
        return TestKafka.values(topic, key).stream().map(JsonPath::from).toList();
    }
}
