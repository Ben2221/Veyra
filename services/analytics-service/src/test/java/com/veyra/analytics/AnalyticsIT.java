package com.veyra.analytics;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.RestAssured;
import io.restassured.path.json.JsonPath;
import io.restassured.response.ValidatableResponse;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The test plays every other service on Kafka. Each test has a month of its own, so reports do not mix. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "veyra.messaging.retry-interval=10ms")
class AnalyticsIT {

    private static final String ORDERS = "veyra.order.events";
    private static final String PAYMENTS = "veyra.payment.events";
    private static final String SHIPMENTS = "veyra.fulfillment.events";
    private static final AtomicInteger NEXT_YEAR = new AtomicInteger(2001);

    private record Event(String topic, Object key, String type, String time, String payload) {
    }

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcClient jdbc;

    private final String month = NEXT_YEAR.getAndIncrement() + "-06-";
    private final String sku = "SKU-" + UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
    }

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void reportsRevenueOnTheDayItMoves() {
        UUID kept = UUID.randomUUID();
        UUID returned = UUID.randomUUID();
        // 23:30 in UTC, whatever the time zone of the server.
        publish(created(kept, 2, "10T23:00:00Z"), paid(kept, 3600, "10T23:30:00Z"));
        publish(created(returned, 1, "10T09:00:00Z"), paid(returned, 1800, "10T10:00:00Z"),
                refunded(returned, 1800, "12T10:00:00Z"));

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(list("revenue")).containsExactly(
                Map.of("date", month + "10", "currency", "USD", "orders", 2, "grossMinor", 5400, "refundedMinor", 0,
                        "netMinor", 5400),
                Map.of("date", month + "12", "currency", "USD", "orders", 0, "grossMinor", 0,
                        "refundedMinor", 1800, "netMinor", -1800)));
        report("products").body("", hasSize(1)).body("[0].sku", equalTo(sku)).body("[0].unitsSold", equalTo(3))
                .body("[0].revenueMinor", equalTo(5400)).body("[0].unitsRefunded", equalTo(1))
                .body("[0].name", equalTo("Stoneware Mug")).body("[0].productId", nullValue());
    }

    /** Every order of arrival, and every repetition, must lead to the same figures. */
    @Test
    void doesNotDependOnTheOrderOfEventsOrCountThemTwice() {
        for (int round = 0; round < 10; round++) {
            UUID order = UUID.randomUUID();
            UUID warehouse = UUID.randomUUID();
            List<Event> events = new java.util.ArrayList<>(List.of(
                    created(order, 1, "01T10:00:00Z"), paid(order, 1800, "01T10:05:00Z"),
                    confirmed(order, "01T10:06:00Z"), shipped(order, warehouse, "02T10:06:00Z"),
                    delivered(order, "04T10:06:00Z")));
            events.addAll(List.copyOf(events));
            Collections.shuffle(events);
            publish(events.toArray(Event[]::new));
        }
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                report("orders").body("placed", equalTo(10)).body("paid", equalTo(10)).body("confirmed", equalTo(10))
                        .body("shipped", equalTo(10)).body("delivered", equalTo(10)).body("failed", equalTo(0)));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                report("products").body("", hasSize(1)).body("[0].unitsSold", equalTo(10)));
        report("revenue").body("", hasSize(1)).body("[0].grossMinor", equalTo(18000));
    }

    @Test
    void reportsWhyOrdersEnded() {
        UUID soldOut = UUID.randomUUID();
        UUID unpaid = UUID.randomUUID();
        UUID cancelled = UUID.randomUUID();
        publish(created(soldOut, 1, "01T10:00:00Z"), created(unpaid, 1, "01T10:00:00Z"),
                created(cancelled, 1, "01T10:00:00Z"), failed(soldOut, "INVENTORY_UNAVAILABLE"),
                failed(unpaid, "PAYMENT_EXPIRED"), event(ORDERS, cancelled, "OrderCancelled", "01T11:00:00Z", """
                        {"orderId": "%s", "customerId": "%s", "requestedBy": "CUSTOMER", "refundRequired": false}
                        """.formatted(cancelled, UUID.randomUUID())),
                event("veyra.inventory.events", soldOut, "InventoryReservationFailed", "01T10:00:01Z", """
                        {"orderId": "%s", "reason": "INSUFFICIENT_STOCK", "unavailableSkus": ["%s"]}
                        """.formatted(soldOut, sku)));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            report("orders").body("placed", equalTo(3)).body("failed", equalTo(2)).body("cancelled", equalTo(1))
                    .body("failureReasons", equalTo(Map.of("INVENTORY_UNAVAILABLE", 1, "PAYMENT_EXPIRED", 1)));
            report("inventory").body("shortages", hasSize(1)).body("shortages[0].sku", equalTo(sku))
                    .body("shortages[0].orders", equalTo(1));
        });
    }

    @Test
    void reportsHowFastWarehousesWork() {
        UUID warehouse = UUID.randomUUID();
        publish(warehouse(warehouse, "SLOW-1", 12, 2), warehouse(warehouse, "OLD-NAME", 99, 1));
        for (int hours = 1; hours <= 3; hours++) {
            UUID order = UUID.randomUUID();
            publish(confirmed(order, "01T10:00:00Z"), shipped(order, warehouse, "01T1" + hours + ":00:00Z"));
            if (hours == 1) {
                publish(delivered(order, "03T11:00:00Z"));
            }
        }
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            Map<String, Object> row = report("fulfillment").extract().jsonPath()
                    .getMap("find { it.warehouseId == '" + warehouse + "' }");
            assertThat(row).containsEntry("code", "SLOW-1").containsEntry("openOrders", 12)
                    .containsEntry("shipped", 3).containsEntry("delivered", 1);
            assertThat(number(row.get("medianHoursToShip"))).isEqualTo(2.0);
            assertThat(number(row.get("slowestTenthHoursToShip"))).isEqualTo(2.8);
            assertThat(number(row.get("medianHoursInTransit"))).isEqualTo(48.0);
        });
    }

    @Test
    void reportsLowStockWithTheNameOfTheProduct() {
        UUID product = UUID.randomUUID();
        publish(event("veyra.catalog.events", product, "ProductCreated", "01T10:00:00Z", """
                {"productId": "%s", "name": "Stoneware Mug", "categoryId": "%s", "status": "ACTIVE", "version": 0,
                 "variants": [{"variantId": "%s", "sku": "%s", "price": {"amountMinor": 1800, "currency": "USD"}}]}
                """.formatted(product, UUID.randomUUID(), UUID.randomUUID(), sku)),
                stock(UUID.randomUUID(), 4, 1, 7), stock(UUID.randomUUID(), 9, 7, 1));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            JsonPath report = report("inventory").extract().jsonPath();
            Map<String, Object> row = report.getMap("lowStock.find { it.sku == '" + sku + "' }");
            assertThat(row).containsEntry("name", "Stoneware Mug").containsEntry("onHand", 13)
                    .containsEntry("reserved", 8).containsEntry("available", 5);
            assertThat(report.getLong("unitsOnHand")).isGreaterThanOrEqualTo(13);
        });
        // Enough again at one warehouse.
        UUID full = UUID.randomUUID();
        publish(stock(full, 50, 0, 2), stock(full, 0, 0, 1));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(report("inventory").extract().jsonPath().getList("lowStock.sku")).doesNotContain(sku));
    }

    @Test
    void refusesUnreasonableRanges() {
        for (String query : List.of("from=2026-02-01&to=2026-01-01", "from=2020-01-01&to=2026-01-01")) {
            given().auth().oauth2(admin()).when().get("/api/v1/admin/analytics/revenue?" + query)
                    .then().statusCode(400).body("code", equalTo("INVALID_RANGE"));
        }
        given().auth().oauth2(admin()).when().get("/api/v1/admin/analytics/revenue?from=yesterday")
                .then().statusCode(400);
        given().auth().oauth2(admin()).when().get("/api/v1/admin/analytics/revenue").then().statusCode(200);
    }

    @Test
    void onlyAdministratorsSeeReports() {
        given().when().get("/api/v1/admin/analytics/revenue").then().statusCode(401);
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "WAREHOUSE_MANAGER"))
                .when().get("/api/v1/admin/analytics/revenue").then().statusCode(403);
    }

    /** The order's event contains an email address, which has no place in reports. */
    @Test
    void storesNoPersonalData() {
        UUID order = UUID.randomUUID();
        publish(created(order, 1, "01T10:00:00Z"));
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.sql("select exists (select 1 from order_facts where order_id = :id and placed_at is not null)")
                        .param("id", order).query(Boolean.class).single());
        assertThat(jdbc.sql("select to_jsonb(o)::text from order_facts o where order_id = :id").param("id", order)
                .query(String.class).single()).doesNotContain("@", "customer");
    }

    private ValidatableResponse report(String name) {
        return given().auth().oauth2(admin()).queryParam("from", month + "01").queryParam("to", month + "30")
                .when().get("/api/v1/admin/analytics/" + name).then().statusCode(200);
    }

    private List<Map<String, Object>> list(String name) {
        return report(name).extract().jsonPath().getList("");
    }

    /** REST Assured reads decimals as float, which would turn 2.8 into 2.79999995. */
    private static double number(Object value) {
        return Double.parseDouble(value.toString());
    }

    private static String admin() {
        return TestIdentity.token(UUID.randomUUID(), "ADMIN");
    }

    private Event created(UUID order, int quantity, String time) {
        return event(ORDERS, order, "OrderCreated", time, """
                {"orderId": "%s", "orderNumber": "VYR-1", "customerId": "%s", "contactEmail": "customer@example.com",
                 "total": {"amountMinor": %d, "currency": "USD"},
                 "lines": [{"sku": "%s", "productName": "Stoneware Mug", "quantity": %d,
                            "unitPrice": {"amountMinor": 1800, "currency": "USD"}}]}
                """.formatted(order, UUID.randomUUID(), quantity * 1800, sku, quantity));
    }

    private Event confirmed(UUID order, String time) {
        return event(ORDERS, order, "OrderConfirmed", time, """
                {"orderId": "%s", "confirmedAt": "%s"}
                """.formatted(order, month + time));
    }

    private Event failed(UUID order, String reason) {
        return event(ORDERS, order, "OrderFailed", "01T11:00:00Z", """
                {"orderId": "%s", "customerId": "%s", "reason": "%s"}
                """.formatted(order, UUID.randomUUID(), reason));
    }

    private Event paid(UUID order, int amount, String time) {
        return event(PAYMENTS, order, "PaymentSucceeded", time, """
                {"orderId": "%s", "paymentId": "%s", "amount": {"amountMinor": %d, "currency": "USD"},
                 "paidAt": "%s"}
                """.formatted(order, UUID.randomUUID(), amount, month + time));
    }

    private Event refunded(UUID order, int amount, String time) {
        return event(PAYMENTS, order, "RefundCompleted", time, """
                {"orderId": "%s", "paymentId": "%s", "refundId": "%s",
                 "amount": {"amountMinor": %d, "currency": "USD"}, "completedAt": "%s"}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID(), amount, month + time));
    }

    private Event shipped(UUID order, UUID warehouse, String time) {
        return event(SHIPMENTS, order, "ShipmentCreated", time, """
                {"orderId": "%s", "warehouseId": "%s", "carrier": "Sample Carrier", "trackingNumber": "T-1",
                 "shippedAt": "%s"}
                """.formatted(order, warehouse, month + time));
    }

    private Event delivered(UUID order, String time) {
        return event(SHIPMENTS, order, "ShipmentDelivered", time, """
                {"orderId": "%s", "shipmentId": "%s", "deliveredAt": "%s"}
                """.formatted(order, UUID.randomUUID(), month + time));
    }

    private Event warehouse(UUID id, String code, int openOrders, int version) {
        return event("veyra.fulfillment.warehouse.events", id, "WarehouseUpdated", "01T10:00:00Z", """
                {"warehouseId": "%s", "code": "%s", "name": "Test", "active": true, "priority": 1,
                 "dailyCapacity": 100, "openOrders": %d, "version": %d}
                """.formatted(id, code, openOrders, version));
    }

    private Event stock(UUID warehouse, int onHand, int reserved, int version) {
        return event("veyra.inventory.stock.events", sku, "StockLevelChanged", "01T10:00:00Z", """
                {"stockItemId": "%s", "sku": "%s", "warehouseId": "%s", "onHand": %d, "reserved": %d,
                 "available": %d, "stockVersion": %d}
                """.formatted(UUID.randomUUID(), sku, warehouse, onHand, reserved, onHand - reserved, version));
    }

    /** @param time day and time within the month of this test */
    private Event event(String topic, Object key, String type, String time, String payload) {
        return new Event(topic, key, type, month + time, payload);
    }

    private static void publish(Event... events) {
        for (Event event : events) {
            TestKafka.send(event.topic(), event.key(), """
                    {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                     "occurredAt": "%s", "correlationId": "%s", "causationId": null, "payload": %s}
                    """.formatted(UUID.randomUUID(), event.type(), UUID.randomUUID(), event.time(),
                    UUID.randomUUID(), event.payload()));
        }
    }
}
