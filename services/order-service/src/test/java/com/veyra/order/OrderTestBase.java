package com.veyra.order;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.veyra.order.application.OrderSagaService;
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
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The tests play the parts of the other services on Kafka. The deadline job is idle; tests call it themselves. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "veyra.order.deadline-check-interval=PT1H", "veyra.outbox.interval=50ms",
        "veyra.messaging.retry-interval=10ms"})
abstract class OrderTestBase {

    static final String COMMANDS = "veyra.inventory.commands";
    static final String REPLIES = "veyra.inventory.events";
    static final String PAYMENT_COMMANDS = "veyra.payment.commands";
    static final String PAYMENT_REPLIES = "veyra.payment.events";
    static final String FULFILLMENT_COMMANDS = "veyra.fulfillment.commands";
    static final String FULFILLMENT_REPLIES = "veyra.fulfillment.events";
    static final String EVENTS = "veyra.order.events";
    static final StubShop SHOP = new StubShop();

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    OrderSagaService saga;

    final UUID customerId = UUID.randomUUID();
    final String token = TestIdentity.token(customerId, "CUSTOMER");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
        registry.add("veyra.services.cart", SHOP::url);
        registry.add("veyra.services.catalog", SHOP::url);
    }

    @BeforeEach
    void fillCart() {
        RestAssured.port = port;
        SHOP.prices.put("MUG", 1800L);
        SHOP.prices.put("BOTTLE", 2900L);
        SHOP.carts.put(token, Map.of("MUG", 2, "BOTTLE", 1));
    }

    RequestSpecification customer() {
        return given().auth().oauth2(token).contentType(ContentType.JSON);
    }

    Response checkOut(UUID key, long expectedTotal) {
        return customer().header("Idempotency-Key", key).body(checkoutBody(expectedTotal))
                .when().post("/api/v1/orders");
    }

    UUID placeOrder() {
        return UUID.fromString(checkOut(UUID.randomUUID(), 6500).then().statusCode(201).extract().path("id"));
    }

    static String checkoutBody(long expectedTotal) {
        return """
                {"expectedTotal": {"amountMinor": %d, "currency": "USD"}, "contactEmail": "customer@example.com",
                 "shippingAddress": {"recipient": "Sample Customer", "line1": "1 Example Street",
                                     "city": "Springfield", "postalCode": "12345", "countryCode": "US"}}
                """.formatted(expectedTotal);
    }

    Response cancel(UUID order) {
        return customer().when().post("/api/v1/orders/" + order + "/cancel");
    }

    JsonPath order(UUID order) {
        return customer().when().get("/api/v1/orders/" + order).then().statusCode(200).extract().jsonPath();
    }

    void awaitStatus(UUID order, String status) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(order(order).getString("status")).isEqualTo(status));
    }

    /** Waits until exactly these message types were sent about the order, and returns them. */
    List<JsonPath> awaitMessages(String topic, UUID order, String... types) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(messages(topic, order)).extracting(message -> message.getString("eventType"))
                        .containsExactly(types));
        return messages(topic, order);
    }

    static List<JsonPath> messages(String topic, UUID order) {
        return TestKafka.values(topic, order).stream().map(JsonPath::from).toList();
    }

    /** @return the event ID */
    static UUID reply(UUID order, String type, String payload) {
        return send(REPLIES, order, type, payload);
    }

    static UUID paymentReply(UUID order, String type, String payload) {
        return send(PAYMENT_REPLIES, order, type, payload);
    }

    static UUID fulfillmentReply(UUID order, String type, String payload) {
        return send(FULFILLMENT_REPLIES, order, type, payload);
    }

    static UUID replyFulfillmentCancelled(UUID order) {
        return fulfillmentReply(order, "FulfillmentCancelled", """
                {"orderId": "%s", "fulfillmentId": "%s"}
                """.formatted(order, UUID.randomUUID()));
    }

    private static UUID send(String topic, UUID order, String type, String payload) {
        UUID eventId = UUID.randomUUID();
        TestKafka.send(topic, order, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": %s}
                """.formatted(eventId, type, order, UUID.randomUUID(), payload));
        return eventId;
    }

    static UUID replyReserved(UUID order) {
        return reply(order, "InventoryReserved", """
                {"orderId": "%s", "reservationId": "%s", "warehouseId": "%s", "expiresAt": "2026-12-17T10:30:00Z",
                 "lines": [{"sku": "MUG", "quantity": 2}]}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID()));
    }

    static void replyFailed(UUID order) {
        reply(order, "InventoryReservationFailed", """
                {"orderId": "%s", "reason": "INSUFFICIENT_STOCK", "unavailableSkus": ["MUG"]}
                """.formatted(order));
    }

    static UUID replyReleased(UUID order, String reason) {
        return reply(order, "InventoryReleased", """
                {"orderId": "%s", "reservationId": null, "reason": "%s"}
                """.formatted(order, reason));
    }

    static UUID replyInitiated(UUID order, UUID payment) {
        return paymentReply(order, "PaymentInitiated", """
                {"orderId": "%s", "paymentId": "%s", "provider": "simulator",
                 "amount": {"amountMinor": 6500, "currency": "USD"}}
                """.formatted(order, payment));
    }

    static UUID replyPaid(UUID order, UUID payment) {
        return paymentReply(order, "PaymentSucceeded", """
                {"orderId": "%s", "paymentId": "%s", "amount": {"amountMinor": 6500, "currency": "USD"},
                 "paidAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, payment));
    }

    static UUID replyPaymentFailed(UUID order, String reason) {
        return paymentReply(order, "PaymentFailed", """
                {"orderId": "%s", "paymentId": null, "reason": "%s"}
                """.formatted(order, reason));
    }

    UUID payableOrder() {
        return payableOrder(UUID.randomUUID());
    }

    UUID payableOrder(UUID payment) {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        replyInitiated(order, payment);
        awaitStatus(order, "PAYMENT_PENDING");
        return order;
    }

    UUID paidOrder() {
        return paidOrder(UUID.randomUUID());
    }

    UUID paidOrder(UUID payment) {
        UUID order = payableOrder(payment);
        replyPaid(order, payment);
        awaitCommitted(order);
        return order;
    }

    /** @return the reservation that the saga wants to commit */
    UUID awaitCommitted(UUID order) {
        return awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation").getLast()
                .getUUID("payload.reservationId");
    }

    static UUID replyCommitted(UUID order) {
        return replyCommitted(order, UUID.randomUUID());
    }

    static UUID replyCommitted(UUID order, UUID reservation) {
        return replyCommitted(order, reservation, UUID.randomUUID());
    }

    static UUID replyCommitted(UUID order, UUID reservation, UUID warehouse) {
        return reply(order, "InventoryCommitted", """
                {"orderId": "%s", "reservationId": "%s", "warehouseId": "%s"}
                """.formatted(order, reservation, warehouse));
    }

    static UUID replyRefunded(UUID order, UUID refund) {
        return paymentReply(order, "RefundCompleted", """
                {"orderId": "%s", "paymentId": "%s", "refundId": "%s",
                 "amount": {"amountMinor": 6500, "currency": "USD"}, "completedAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID(), refund));
    }

    void makeOverdue(UUID order) {
        jdbc.sql("""
                update order_sagas set deadline_at = now() - interval '1 second'
                where order_id = :order and deadline_at is not null
                """).param("order", order).update();
    }

    void advanceOverdue() {
        while (saga.advanceNextOverdue()) {
            // Each call handles one.
        }
    }

    String step(UUID order) {
        return jdbc.sql("select step from order_sagas where order_id = :order").param("order", order)
                .query(String.class).single();
    }

    /** Waits until every reply sent so far about the order was handled. */
    void awaitProcessed(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.sql("select exists (select 1 from processed_messages where event_id = :id)")
                        .param("id", eventId).query(Boolean.class).single());
    }
}
