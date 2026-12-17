package com.veyra.fulfillment;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.veyra.fulfillment.warehouse.WarehouseService;
import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The test plays the Order Service on Kafka. The job that announces the load is idle; a test calls it itself. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed",
        "veyra.fulfillment.load-interval=PT1H", "veyra.outbox.interval=50ms",
        "veyra.messaging.retry-interval=10ms"})
class FulfillmentIT {

    private static final String COMMANDS = "veyra.fulfillment.commands";
    private static final String EVENTS = "veyra.fulfillment.events";
    private static final String WAREHOUSE_EVENTS = "veyra.fulfillment.warehouse.events";
    private static final String EAST = "0197a1c0-0000-7000-8000-00000000e001";

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    WarehouseService warehouses;

    private final UUID order = UUID.randomUUID();
    private final UUID correlation = UUID.randomUUID();
    private final UUID managerId = UUID.randomUUID();
    private final String manager = TestIdentity.token(managerId, "WAREHOUSE_MANAGER");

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
    void shipsAnOrder() {
        String id = requestedOrder(order);
        manager().when().get("/api/v1/fulfillment/orders/" + id).then().statusCode(200)
                .body("status", equalTo("ASSIGNED")).body("recipient", equalTo("Sample Customer"))
                .body("address.city", equalTo("Springfield")).body("address.line2", nullValue())
                .body("lines.sku", contains("BOTTLE", "MUG")).body("shipment", nullValue());

        act(id, "pick").then().statusCode(200).body("status", equalTo("PICKING"));
        // Pressing the button twice changes nothing.
        act(id, "pick").then().statusCode(200).body("status", equalTo("PICKING"));
        act(id, "pack").then().statusCode(200).body("status", equalTo("PACKED"));
        String tracking = "T-" + order;
        ship(id, tracking).then().statusCode(200).body("status", equalTo("SHIPPED"))
                .body("shipment.trackingNumber", equalTo(tracking)).body("shipment.deliveredAt", nullValue());
        ship(id, tracking).then().statusCode(200);
        ship(id, "another").then().statusCode(409).body("code", equalTo("INVALID_FULFILLMENT_STATE"));
        act(id, "deliver").then().statusCode(200).body("status", equalTo("DELIVERED"))
                .body("shipment.deliveredAt", notNullValue());
        act(id, "deliver").then().statusCode(200);

        List<JsonPath> events = awaitEvents(order, "FulfillmentStarted", "ShipmentCreated", "ShipmentDelivered");
        assertThat(events).allSatisfy(event ->
                // The requests of the staff belong to the flow of the order.
                assertThat(event.getString("correlationId")).isEqualTo(correlation.toString()));
        assertThat(events.get(1).getString("payload.trackingNumber")).isEqualTo(tracking);
        assertThat(events.get(1).getString("payload.warehouseId")).isEqualTo(EAST);
        assertThat(jdbc.sql("select action from audit_log where actor_id = :manager order by occurred_at, id")
                .param("manager", managerId).query(String.class).list())
                .containsExactly("FULFILLMENT_PICKING", "FULFILLMENT_PACKED", "FULFILLMENT_SHIPPED",
                        "FULFILLMENT_DELIVERED");
    }

    @Test
    void refusesStepsOutOfOrder() {
        String id = requestedOrder(order);
        act(id, "pack").then().statusCode(409).body("code", equalTo("INVALID_FULFILLMENT_STATE"));
        ship(id, "T-" + order).then().statusCode(409);
        act(id, "deliver").then().statusCode(409);
        act(UUID.randomUUID().toString(), "pick").then().statusCode(404);
        assertThat(jdbc.sql("select count(*) from shipments where tracking_number = :number")
                .param("number", "T-" + order).query(Integer.class).single()).isZero();
    }

    @Test
    void refusesATrackingNumberThatIsInUse() {
        UUID other = UUID.randomUUID();
        ship(packedOrder(other), "T-" + other).then().statusCode(200);
        String id = packedOrder(order);
        ship(id, "T-" + other).then().statusCode(409).body("code", equalTo("TRACKING_NUMBER_USED"));
        ship(id, "T-" + order).then().statusCode(200);
        given().auth().oauth2(manager).contentType(ContentType.JSON).body("{\"carrier\": \"\"}")
                .when().post("/api/v1/fulfillment/orders/" + id + "/ship").then().statusCode(400);
    }

    @Test
    void cancelsAnOrderThatHasNotShipped() {
        String id = packedOrder(order);
        cancel(order);
        awaitEvents(order, "FulfillmentStarted", "FulfillmentCancelled");
        ship(id, "T-" + order).then().statusCode(409).body("code", equalTo("INVALID_FULFILLMENT_STATE"));
        // The Order Service asks again if the answer does not arrive.
        cancel(order);
        awaitEvents(order, "FulfillmentStarted", "FulfillmentCancelled", "FulfillmentCancelled");
    }

    @Test
    void doesNotCancelAnOrderThatHasShipped() {
        ship(packedOrder(order), "T-" + order).then().statusCode(200);
        cancel(order);
        List<JsonPath> events = awaitEvents(order, "FulfillmentStarted", "ShipmentCreated",
                "FulfillmentCancellationRejected");
        assertThat(events.getLast().getString("payload.shipmentId"))
                .isEqualTo(events.get(1).getString("payload.shipmentId"));
    }

    /** The race of docs/testing.md: exactly one outcome wins, and everybody is told the same one. */
    @Test
    void shippingWhileTheCustomerCancelsHasOneOutcome() throws Exception {
        int shipped = 0;
        int rounds = 30;
        // Moves towards the moment at which both arrive together, wherever that is on this machine.
        long headStart = 0;
        for (int round = 0; round < rounds; round++) {
            UUID raced = UUID.randomUUID();
            String id = packedOrder(raced);
            int status;
            try (var thread = Executors.newSingleThreadExecutor()) {
                CountDownLatch start = new CountDownLatch(1);
                var shipment = thread.submit(() -> {
                    start.await();
                    return ship(id, "T-" + raced).statusCode();
                });
                start.countDown();
                Thread.sleep(headStart);
                cancel(raced);
                status = shipment.get();
            }
            headStart = Math.max(0, headStart + (status == 200 ? -3 : 3));
            assertThat(status).isIn(200, 409);
            if (status == 200) {
                shipped++;
                awaitEvents(raced, "FulfillmentStarted", "ShipmentCreated", "FulfillmentCancellationRejected");
            } else {
                awaitEvents(raced, "FulfillmentStarted", "FulfillmentCancelled");
            }
        }
        System.out.println("Race between shipping and cancelling: " + shipped + " of " + rounds + " shipped");
        // Otherwise there was no race, and the test would prove nothing.
        assertThat(shipped).isBetween(1, rounds - 1);
    }

    /** Possible only if messages are replayed out of order. */
    @Test
    void neverShipsAnOrderThatWasCancelledFirst() {
        cancel(order);
        awaitEvents(order, "FulfillmentCancelled");
        request(order, EAST);
        awaitEvents(order, "FulfillmentCancelled", "FulfillmentCancelled");
        manager().queryParam("orderId", order).when().get("/api/v1/fulfillment/orders")
                .then().body("totalItems", equalTo(0));
    }

    @Test
    void answersARepeatedRequestWithItsCurrentState() {
        String id = requestedOrder(order);
        act(id, "pick").then().statusCode(200);
        request(order, EAST);
        awaitEvents(order, "FulfillmentStarted", "FulfillmentStarted");
        manager().queryParam("orderId", order).when().get("/api/v1/fulfillment/orders")
                .then().body("totalItems", equalTo(1)).body("items[0].itemCount", equalTo(3));
    }

    @Test
    void aRequestForAnUnknownWarehouseIsADeadLetter() {
        request(order, UUID.randomUUID().toString());
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(COMMANDS + ".fulfillment.dlt", order).size() == 1);
    }

    @Test
    void listsTheOldestWorkFirst() {
        UUID later = UUID.randomUUID();
        String warehouse = createWarehouse(newCode()).then().statusCode(201).extract().path("id");
        requestedOrder(order, warehouse);
        requestedOrder(later, warehouse);
        manager().queryParam("warehouseId", warehouse).queryParam("status", "ASSIGNED")
                .when().get("/api/v1/fulfillment/orders")
                .then().statusCode(200).body("items.orderId", contains(order.toString(), later.toString()));
        manager().queryParam("status", "LOST").when().get("/api/v1/fulfillment/orders").then().statusCode(400);
    }

    @Test
    void administratorsManageWarehouses() {
        String code = newCode();
        JsonPath created = createWarehouse(code).then().statusCode(201).body("openOrders", equalTo(0))
                .extract().jsonPath();
        createWarehouse(code).then().statusCode(409).body("code", equalTo("WAREHOUSE_CODE_USED"));
        String id = created.getString("id");

        admin().body(warehouse("\"version\": 0", 50, false)).when().put("/api/v1/admin/warehouses/" + id)
                .then().statusCode(200).body("active", equalTo(false)).body("version", equalTo(1));
        admin().body(warehouse("\"version\": 0", 60, true)).when().put("/api/v1/admin/warehouses/" + id)
                .then().statusCode(409).body("code", equalTo("VERSION_CONFLICT"));
        admin().body(warehouse("\"version\": 0", 60, true)).when()
                .put("/api/v1/admin/warehouses/" + UUID.randomUUID()).then().statusCode(404);
        admin().body(warehouse("\"version\": 1", -1, true)).when().put("/api/v1/admin/warehouses/" + id)
                .then().statusCode(400).body("code", equalTo("VALIDATION_FAILED"));

        List<JsonPath> events = awaitWarehouseEvents(id, 2);
        assertThat(events.getLast().getBoolean("payload.active")).isFalse();
        assertThat(events.getLast().getInt("payload.dailyCapacity")).isEqualTo(50);
        assertThat(events).extracting(event -> event.getInt("payload.version")).containsExactly(1, 2);
        assertThat(jdbc.sql("select action from audit_log where target_id = cast(:id as uuid) order by occurred_at, id")
                .param("id", id).query(String.class).list())
                .containsExactly("WAREHOUSE_CREATED", "WAREHOUSE_CHANGED");
    }

    /** Inventory needs the number of open orders to choose a warehouse. */
    @Test
    void announcesTheLoadOfAWarehouseOnlyWhenItChanges() {
        String warehouse = createWarehouse(newCode()).then().statusCode(201).extract().path("id");
        String id = requestedOrder(order, warehouse);
        warehouses.announceLoad();
        warehouses.announceLoad();
        assertThat(awaitWarehouseEvents(warehouse, 2).getLast().getInt("payload.openOrders")).isEqualTo(1);

        act(id, "pick");
        act(id, "pack");
        warehouses.announceLoad();
        ship(id, "T-" + order).then().statusCode(200);
        warehouses.announceLoad();
        List<JsonPath> events = awaitWarehouseEvents(warehouse, 3);
        assertThat(events.getLast().getInt("payload.openOrders")).isZero();
        assertThat(events.getLast().getInt("payload.version")).isEqualTo(3);
        // A change by the system does not get in the way of somebody who edits the warehouse.
        admin().body(warehouse("\"version\": 0", 50, true)).when().put("/api/v1/admin/warehouses/" + warehouse)
                .then().statusCode(200).body("openOrders", equalTo(0));
    }

    @Test
    void announcesTheSampleWarehouses() {
        assertThat(awaitWarehouseEvents(EAST, 1).getFirst().getString("payload.code")).isEqualTo("EAST-1");
        manager().when().get("/api/v1/admin/warehouses").then().statusCode(200)
                .body("code", hasItems("EAST-1", "WEST-1"));
    }

    @Test
    void onlyStaffMayAct() {
        String id = requestedOrder(order);
        given().when().get("/api/v1/fulfillment/orders").then().statusCode(401);
        var customer = given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER"));
        customer.when().post("/api/v1/fulfillment/orders/" + id + "/pick").then().statusCode(403);
        // Managers see warehouses, but only administrators change them.
        manager().contentType(ContentType.JSON).body(warehouse("\"code\": \"" + newCode() + "\"", 10, true))
                .when().post("/api/v1/admin/warehouses").then().statusCode(403);
        manager().when().get("/api/v1/admin/dead-letters/fulfillment").then().statusCode(403);
    }

    private RequestSpecification manager() {
        return given().auth().oauth2(manager);
    }

    private static RequestSpecification admin() {
        return given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN")).contentType(ContentType.JSON);
    }

    private Response act(String id, String action) {
        return manager().when().post("/api/v1/fulfillment/orders/" + id + "/" + action);
    }

    private Response ship(String id, String trackingNumber) {
        return manager().contentType(ContentType.JSON)
                .body(Map.of("carrier", "Sample Carrier", "trackingNumber", trackingNumber))
                .when().post("/api/v1/fulfillment/orders/" + id + "/ship");
    }

    private static Response createWarehouse(String code) {
        return admin().body(warehouse("\"code\": \"" + code + "\"", 100, true))
                .when().post("/api/v1/admin/warehouses");
    }

    private static String warehouse(String firstField, int capacity, boolean active) {
        return """
                {%s, "name": "Test", "active": %s, "priority": 5, "dailyCapacity": %d,
                 "address": {"line1": "1 Example Street", "city": "Springfield", "postalCode": "12345",
                             "countryCode": "US"}}
                """.formatted(firstField, active, capacity);
    }

    private static String newCode() {
        return "T-" + Long.toString(System.nanoTime(), 36).toUpperCase(java.util.Locale.ROOT);
    }

    /** @return the ID of the fulfillment order */
    private String requestedOrder(UUID orderId) {
        return requestedOrder(orderId, EAST);
    }

    private String requestedOrder(UUID orderId, String warehouse) {
        request(orderId, warehouse);
        await().atMost(Duration.ofSeconds(30)).until(() -> find(orderId) != null);
        return find(orderId);
    }

    private String find(UUID orderId) {
        return manager().queryParam("orderId", orderId).when().get("/api/v1/fulfillment/orders")
                .then().statusCode(200).extract().path("items[0].id");
    }

    private String packedOrder(UUID orderId) {
        String id = requestedOrder(orderId);
        act(id, "pick").then().statusCode(200);
        act(id, "pack").then().statusCode(200);
        return id;
    }

    private void request(UUID orderId, String warehouse) {
        send(orderId, "FulfillmentRequested", """
                {"orderId": "%s", "orderNumber": "VYR-1", "warehouseId": "%s",
                 "shippingAddress": {"recipient": "Sample Customer", "line1": "1 Example Street",
                                     "city": "Springfield", "postalCode": "12345", "countryCode": "US"},
                 "lines": [{"sku": "MUG", "quantity": 2}, {"sku": "BOTTLE", "quantity": 1}]}
                """.formatted(orderId, warehouse));
    }

    private void cancel(UUID orderId) {
        send(orderId, "CancelFulfillment", "{\"orderId\": \"" + orderId + "\"}");
    }

    private void send(UUID orderId, String type, String payload) {
        TestKafka.send(COMMANDS, orderId, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": %s}
                """.formatted(UUID.randomUUID(), type, orderId, correlation, payload));
    }

    /** Waits until exactly these events were sent about the order, and returns them. */
    private static List<JsonPath> awaitEvents(UUID orderId, String... types) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(events(EVENTS, orderId)).extracting(event -> event.getString("eventType"))
                        .containsExactly(types));
        return events(EVENTS, orderId);
    }

    private static List<JsonPath> awaitWarehouseEvents(String id, int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> events(WAREHOUSE_EVENTS, id).size() >= count);
        return events(WAREHOUSE_EVENTS, id);
    }

    private static List<JsonPath> events(String topic, Object key) {
        return TestKafka.values(topic, key).stream().map(JsonPath::from).toList();
    }
}
