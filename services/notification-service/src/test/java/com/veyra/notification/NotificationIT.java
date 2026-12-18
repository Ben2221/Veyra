package com.veyra.notification;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.RestAssured;
import io.restassured.path.json.JsonPath;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** The test plays the other services on Kafka and reads the emails in Mailpit. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "veyra.notification.worker-interval=PT0.05S", "veyra.notification.retry-interval=PT0.05S",
        "veyra.messaging.retry-interval=10ms"})
class NotificationIT {

    private static final String ORDERS = "veyra.order.events";
    private static final String PAYMENTS = "veyra.payment.events";
    private static final String SHIPMENTS = "veyra.fulfillment.events";
    private static final GenericContainer<?> MAILPIT =
            new GenericContainer<>(DockerImageName.parse("axllent/mailpit:v1.34.1")).withExposedPorts(1025, 8025);

    static {
        MAILPIT.start();
    }

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    JavaMailSenderImpl mail;

    private final UUID order = UUID.randomUUID();
    private final String address = "customer-" + order + "@example.com";
    private final UUID adminId = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
        registry.add("spring.mail.host", MAILPIT::getHost);
        registry.add("spring.mail.port", () -> MAILPIT.getMappedPort(1025));
    }

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void writesAboutEveryStepOfAnOrder() {
        orderCreated();
        send(PAYMENTS, "PaymentSucceeded", "\"amount\": {\"amountMinor\": 3600, \"currency\": \"USD\"}");
        send(ORDERS, "OrderConfirmed", "\"cartId\": \"" + UUID.randomUUID() + "\"");
        shipped();
        send(SHIPMENTS, "ShipmentDelivered", "\"shipmentId\": \"" + UUID.randomUUID() + "\"");
        // Not every event is worth an email.
        send(SHIPMENTS, "FulfillmentStarted", "\"ignored\": true");

        awaitEmails("We received your payment (VYR-7)", "Your order is confirmed (VYR-7)",
                "Your order is on its way (VYR-7)", "Your order was delivered (VYR-7)");
        assertThat(textOf("We received your payment (VYR-7)")).contains("36.00 USD");
        assertThat(textOf("Your order is on its way (VYR-7)")).contains("Carrier: Sample Carrier", "T-1");
    }

    @Test
    void writesAboutACancelledAndRefundedOrder() {
        orderCreated();
        send(ORDERS, "OrderCancelled", "\"requestedBy\": \"CUSTOMER\", \"refundRequired\": true");
        send(PAYMENTS, "RefundCompleted", "\"amount\": {\"amountMinor\": 3600, \"currency\": \"USD\"}");
        awaitEmails("Your order is cancelled (VYR-7)", "We returned your payment (VYR-7)");
        assertThat(textOf("Your order is cancelled (VYR-7)")).contains("returning your payment");
    }

    @Test
    void writesAboutAFailedOrder() {
        orderCreated();
        send(ORDERS, "OrderFailed", "\"reason\": \"PAYMENT_EXPIRED\"");
        awaitEmails("Your order was closed (VYR-7)");
    }

    /** The topics are independent, so a payment can be known before its order. */
    @Test
    void waitsUntilItKnowsWhomToWriteTo() {
        UUID early = shipped();
        awaitProcessed(early);
        assertThat(status()).isEqualTo("PENDING");
        orderCreated();
        awaitEmails("Your order is on its way (VYR-7)");
    }

    /** A service that is asked again repeats its event with a new ID. */
    @Test
    void writesOnceAboutARepeatedEvent() {
        orderCreated();
        shipped();
        awaitEmails("Your order is on its way (VYR-7)");
        awaitProcessed(shipped());
        // Anything the repeated event caused would be sent before this one.
        send(SHIPMENTS, "ShipmentDelivered", "\"shipmentId\": \"" + UUID.randomUUID() + "\"");
        awaitEmails("Your order is on its way (VYR-7)", "Your order was delivered (VYR-7)");
    }

    @Test
    void givesUpAfterTenAttemptsUntilAnOperatorTriesAgain() {
        int working = mail.getPort();
        String id;
        try {
            // Nothing listens there.
            mail.setPort(1);
            orderCreated();
            shipped();
            await().atMost(Duration.ofSeconds(60)).until(() -> "FAILED".equals(status()));
            JsonPath failed = admin().queryParam("status", "FAILED").queryParam("orderId", order)
                    .when().get("/api/v1/admin/notifications").then().statusCode(200)
                    .body("totalItems", equalTo(1)).body("items[0].attempts", equalTo(10)).extract().jsonPath();
            id = failed.getString("items[0].id");
            assertThat(failed.getString("items[0].lastError")).isNotBlank().doesNotContain("@");
        } finally {
            mail.setPort(working);
        }
        admin().when().post("/api/v1/admin/notifications/" + id + "/retry").then().statusCode(202);
        awaitEmails("Your order is on its way (VYR-7)");
        await().atMost(Duration.ofSeconds(30)).until(() -> "SENT".equals(status()));
        admin().when().post("/api/v1/admin/notifications/" + id + "/retry")
                .then().statusCode(409).body("code", equalTo("NOTHING_TO_RETRY"));
        assertThat(jdbc.sql("select action from audit_log where actor_id = :admin").param("admin", adminId)
                .query(String.class).list()).containsExactly("NOTIFICATION_RETRIED");
    }

    @Test
    void onlyAdministratorsSeeNotifications() {
        given().when().get("/api/v1/admin/notifications").then().statusCode(401);
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER"))
                .when().get("/api/v1/admin/notifications").then().statusCode(403);
    }

    private RequestSpecification admin() {
        return given().auth().oauth2(TestIdentity.token(adminId, "ADMIN"));
    }

    private void orderCreated() {
        send(ORDERS, "OrderCreated", """
                "orderNumber": "VYR-7", "customerId": "%s", "contactEmail": "%s",
                "total": {"amountMinor": 3600, "currency": "USD"}, "lines": []
                """.formatted(UUID.randomUUID(), address));
    }

    private UUID shipped() {
        return send(SHIPMENTS, "ShipmentCreated", "\"carrier\": \"Sample Carrier\", \"trackingNumber\": \"T-1\"");
    }

    private UUID send(String topic, String type, String fields) {
        UUID eventId = UUID.randomUUID();
        TestKafka.send(topic, order, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": {"orderId": "%s", %s}}
                """.formatted(eventId, type, order, UUID.randomUUID(), order, fields));
        return eventId;
    }

    private void awaitProcessed(UUID eventId) {
        await().atMost(Duration.ofSeconds(30)).until(() ->
                jdbc.sql("select exists (select 1 from processed_messages where event_id = :id)")
                        .param("id", eventId).query(Boolean.class).single());
    }

    private String status() {
        return jdbc.sql("select status from notifications where order_id = :order").param("order", order)
                .query(String.class).optional().orElse(null);
    }

    /** Waits until the customer has got exactly these emails, in any order. */
    private void awaitEmails(String... subjects) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(inbox().<String>getList("messages.Subject")).containsExactlyInAnyOrder(subjects));
    }

    private String textOf(String subject) {
        List<String> ids = inbox().getList("messages.findAll { it.Subject == '" + subject + "' }.ID");
        return mailpit().when().get("/api/v1/message/" + ids.getFirst()).then().statusCode(200)
                .extract().path("Text");
    }

    private JsonPath inbox() {
        return mailpit().queryParam("query", "to:\"" + address + "\"").when().get("/api/v1/search")
                .then().statusCode(200).extract().jsonPath();
    }

    private static RequestSpecification mailpit() {
        return given().baseUri("http://" + MAILPIT.getHost()).port(MAILPIT.getMappedPort(8025));
    }
}
