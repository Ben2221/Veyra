package com.veyra.payment;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;

import com.veyra.simulator.PaymentSimulator;
import com.veyra.simulator.Scenario;
import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The test plays the Order Service on Kafka and the customer at the provider. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "veyra.payment.provider=simulator", "veyra.payment.worker-interval=PT0.05S",
        "veyra.payment.retry-interval=PT0.1S", "veyra.payment.reconcile-interval=PT1S",
        "veyra.outbox.interval=50ms", "veyra.messaging.retry-interval=10ms"})
class PaymentIT {

    private static final String COMMANDS = "veyra.payment.commands";
    private static final String EVENTS = "veyra.payment.events";
    private static final String WEBHOOK_SECRET = "test-webhook-secret";
    private static final PaymentSimulator PROVIDER =
            new PaymentSimulator(0, null, "test-api-key", WEBHOOK_SECRET);

    @Value("${local.server.port}")
    int port;
    @Autowired
    JdbcClient jdbc;

    private final UUID order = UUID.randomUUID();
    private final UUID customerId = UUID.randomUUID();
    private final UUID correlation = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
        registry.add("veyra.payment.simulator.url", PROVIDER::url);
        registry.add("veyra.payment.simulator.api-key", () -> "test-api-key");
        registry.add("veyra.payment.simulator.webhook-secret", () -> WEBHOOK_SECRET);
    }

    @BeforeEach
    void connect() {
        RestAssured.port = port;
        PROVIDER.sendWebhooksTo("http://localhost:" + port + "/api/v1/payments/webhooks");
    }

    @AfterEach
    void repair() {
        PROVIDER.setAvailable(true);
    }

    @Test
    void takesAPayment() {
        openPayment();
        payAtProvider(Scenario.APPROVE, 200);

        JsonPath succeeded = awaitEvents("PaymentInitiated", "PaymentSucceeded").getLast();
        assertThat(succeeded.getInt("payload.amount.amountMinor")).isEqualTo(3600);
        // A webhook carries no correlation ID, yet the flow of the order continues.
        assertThat(succeeded.getString("correlationId")).isEqualTo(correlation.toString());
        pay().then().statusCode(200).body("status", equalTo("SUCCEEDED")).body("clientSecret", nullValue());
    }

    @Test
    void aDeclinedCardIsNotTheEnd() {
        openPayment();
        payAtProvider(Scenario.DECLINE, 402);
        payAtProvider(Scenario.APPROVE, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(transactions()).contains("ATTEMPT FAILED", "CAPTURE SUCCEEDED"));
    }

    @Test
    void tenIdenticalWebhooksHaveOneEffect() {
        openPayment();
        payAtProvider(Scenario.APPROVE_WITH_REPEATED_WEBHOOK, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
        assertThat(jdbc.sql("""
                select count(*) from webhook_events e join payments p
                    on p.id = cast(e.payload ->> 'paymentReference' as uuid)
                where p.order_id = :order
                """).param("order", order).query(Integer.class).single()).isEqualTo(1);
        assertThat(transactions()).containsOnlyOnce("CAPTURE SUCCEEDED");
    }

    @Test
    void findsOutAboutAPaymentWhoseWebhookWasLost() {
        openPayment();
        payAtProvider(Scenario.APPROVE_WITHOUT_WEBHOOK, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
    }

    @Test
    void rejectsForgedWebhooks() {
        String body = """
                {"id": "evt_%s", "type": "payment.succeeded", "paymentReference": "%s", "amountMinor": 3600,
                 "currency": "USD", "occurredAt": "2026-12-17T10:00:00Z"}
                """.formatted(UUID.randomUUID(), UUID.randomUUID());
        for (String signature : List.of("t=1,v1=00", PaymentSimulator.sign(body, Instant.now(), "wrong-secret"),
                PaymentSimulator.sign(body, Instant.now().minusSeconds(600), WEBHOOK_SECRET))) {
            given().contentType(ContentType.JSON).header(PaymentSimulator.SIGNATURE_HEADER, signature).body(body)
                    .when().post("/api/v1/payments/webhooks")
                    .then().statusCode(400).body("code", equalTo("INVALID_SIGNATURE"));
        }
        given().contentType(ContentType.JSON).body(body).when().post("/api/v1/payments/webhooks")
                .then().statusCode(400);
    }

    @Test
    void cancelsAnUnpaidPayment() {
        openPayment();
        cancel("EXPIRED");
        JsonPath failed = awaitEvents("PaymentInitiated", "PaymentFailed").getLast();
        assertThat(failed.getString("payload.reason")).isEqualTo("EXPIRED");
        // A repeated command gets the same answer.
        cancel("EXPIRED");
        awaitEvents("PaymentInitiated", "PaymentFailed", "PaymentFailed");
    }

    @Test
    void aCancellationThatComesTooLateReportsSuccess() {
        openPayment();
        payAtProvider(Scenario.APPROVE_WITHOUT_WEBHOOK, 200);
        cancel("EXPIRED");
        assertThat(awaitEventTypes("PaymentSucceeded")).doesNotContain("PaymentFailed");
    }

    @Test
    void payingRacingWithCancellingHasOneOutcome() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID raced = UUID.randomUUID();
            initiate(raced);
            await().atMost(Duration.ofSeconds(30)).until(() -> pay(raced).statusCode() == 200);
            JsonPath payment = pay(raced).jsonPath();
            int status;
            try (var thread = Executors.newSingleThreadExecutor()) {
                var paying = thread.submit(() -> payAtProvider(payment, Scenario.APPROVE).statusCode());
                cancel(raced, "ORDER_CANCELLED");
                status = paying.get();
            }
            String expected = status == 200 ? "PaymentSucceeded" : "PaymentFailed";
            String other = status == 200 ? "PaymentFailed" : "PaymentSucceeded";
            await().atMost(Duration.ofSeconds(30)).until(() -> types(raced).contains(expected));
            assertThat(types(raced)).doesNotContain(other);
        }
    }

    @Test
    void aCancellationThatArrivesFirstPreventsThePayment() {
        cancel("ORDER_CANCELLED");
        JsonPath failed = awaitEvents("PaymentFailed").getFirst();
        assertThat(failed.getString("payload.paymentId")).isNull();
        initiate(order);
        awaitEvents("PaymentFailed", "PaymentFailed");
        pay().then().statusCode(409).body("code", equalTo("PAYMENT_NOT_READY"));
    }

    /** Nobody knows whether the customer has paid, so nothing may be announced. */
    @Test
    void anUnreachableProviderDecidesNothing() throws Exception {
        openPayment();
        PROVIDER.setAvailable(false);
        cancel("EXPIRED");
        await().atMost(Duration.ofSeconds(30)).until(() -> attempts() >= 2);
        assertThat(types(order)).containsExactly("PaymentInitiated");

        PROVIDER.setAvailable(true);
        awaitEvents("PaymentInitiated", "PaymentFailed");
    }

    @Test
    void waitsForTheProviderToCreateThePayment() {
        PROVIDER.setAvailable(false);
        initiate(order);
        await().atMost(Duration.ofSeconds(30)).until(() -> attempts() >= 2);
        pay().then().statusCode(409).body("code", equalTo("PAYMENT_NOT_READY"));
        PROVIDER.setAvailable(true);
        awaitEvents("PaymentInitiated");
    }

    @Test
    void refundsOnceHoweverOftenItIsAsked() {
        openPayment();
        payAtProvider(Scenario.APPROVE, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
        UUID refund = UUID.randomUUID();
        refund(refund, 3600);
        awaitEvents("PaymentInitiated", "PaymentSucceeded", "RefundInitiated", "RefundCompleted");
        refund(refund, 3600);
        awaitEvents("PaymentInitiated", "PaymentSucceeded", "RefundInitiated", "RefundCompleted", "RefundCompleted");

        // A second refund would return more than was paid.
        refund(UUID.randomUUID(), 1);
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(COMMANDS + ".payment.dlt", order).size() == 1);
        assertThat(transactions()).containsOnlyOnce("REFUND SUCCEEDED");
    }

    @Test
    void anOperatorRecordsARefundThatTheProviderRejected() {
        openPayment();
        payAtProvider(Scenario.APPROVE_BUT_REJECT_FIRST_REFUND, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
        UUID refund = UUID.randomUUID();
        refund(refund, 3600);
        JsonPath failed = awaitEvents("PaymentInitiated", "PaymentSucceeded", "RefundInitiated", "RefundFailed")
                .getLast();
        assertThat(failed.getString("payload.reason")).isEqualTo("provider_rejected");

        String path = "/api/v1/admin/payments/" + failed.getString("payload.paymentId") + "/refunds/" + refund
                + "/record";
        String body = "{\"reference\": \"dashboard-42\"}";
        given().auth().oauth2(customer()).contentType(ContentType.JSON).body(body).when().post(path)
                .then().statusCode(403);
        UUID admin = UUID.randomUUID();
        given().auth().oauth2(TestIdentity.token(admin, "ADMIN")).contentType(ContentType.JSON).body(body)
                .when().post(path).then().statusCode(204);
        given().auth().oauth2(TestIdentity.token(admin, "ADMIN")).contentType(ContentType.JSON).body(body)
                .when().post(path).then().statusCode(409).body("code", equalTo("INVALID_REFUND_STATE"));

        awaitEventTypes("RefundCompleted");
        assertThat(jdbc.sql("select details ->> 'reference' from audit_log where actor_id = :admin")
                .param("admin", admin).query(String.class).single()).isEqualTo("dashboard-42");
    }

    @Test
    void aRejectedRefundCanBeRequestedAgain() {
        openPayment();
        payAtProvider(Scenario.APPROVE_BUT_REJECT_FIRST_REFUND, 200);
        awaitEvents("PaymentInitiated", "PaymentSucceeded");
        UUID refund = UUID.randomUUID();
        refund(refund, 3600);
        awaitEvents("PaymentInitiated", "PaymentSucceeded", "RefundInitiated", "RefundFailed");
        refund(refund, 3600);
        awaitEvents("PaymentInitiated", "PaymentSucceeded", "RefundInitiated", "RefundFailed", "RefundInitiated",
                "RefundCompleted");
    }

    @Test
    void refusesAnEndlessWebhook() {
        given().contentType(ContentType.JSON).body("x".repeat(100_000)).when().post("/api/v1/payments/webhooks")
                .then().statusCode(400).body("code", equalTo("WEBHOOK_TOO_LARGE"));
    }

    @Test
    void paymentsArePrivate() {
        String payment = openPayment().getString("id");
        String stranger = TestIdentity.token(UUID.randomUUID(), "CUSTOMER");
        given().auth().oauth2(customer()).when().get("/api/v1/payments/" + payment).then().statusCode(200);
        given().auth().oauth2(stranger).when().get("/api/v1/payments/" + payment).then().statusCode(404);
        given().auth().oauth2(stranger).contentType(ContentType.JSON).body("{\"orderId\": \"" + order + "\"}")
                .when().post("/api/v1/payments").then().statusCode(409);
        given().when().get("/api/v1/payments/" + payment).then().statusCode(401);
        given().auth().oauth2(customer()).when().get("/api/v1/admin/payments").then().statusCode(403);
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN")).queryParam("size", 100)
                .queryParam("status", "OPEN").when().get("/api/v1/admin/payments")
                .then().statusCode(200).body("items.id", hasItem(payment));
        // A client cannot choose the amount.
        given().auth().oauth2(customer()).contentType(ContentType.JSON)
                .body("{\"orderId\": \"" + order + "\", \"amountMinor\": 1}")
                .when().post("/api/v1/payments").then().statusCode(400);
    }

    private JsonPath openPayment() {
        initiate(order);
        awaitEvents("PaymentInitiated");
        return pay().then().statusCode(200).body("status", equalTo("OPEN")).extract().jsonPath();
    }

    private void initiate(UUID orderId) {
        send(orderId, "InitiatePayment", """
                {"orderId": "%s", "customerId": "%s", "amount": {"amountMinor": 3600, "currency": "USD"},
                 "payBefore": "%s"}
                """.formatted(orderId, customerId, Instant.now().plusSeconds(900)));
    }

    private void cancel(String reason) {
        cancel(order, reason);
    }

    private void cancel(UUID orderId, String reason) {
        send(orderId, "CancelPayment", """
                {"orderId": "%s", "reason": "%s"}
                """.formatted(orderId, reason));
    }

    private void refund(UUID refundId, int amount) {
        send(order, "RefundPayment", """
                {"orderId": "%s", "refundId": "%s", "amount": {"amountMinor": %d, "currency": "USD"},
                 "reason": "ORDER_CANCELLED"}
                """.formatted(order, refundId, amount));
    }

    private void send(UUID orderId, String type, String payload) {
        TestKafka.send(COMMANDS, orderId, """
                {"eventId": "%s", "eventType": "%s", "eventVersion": 1, "aggregateId": "%s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%s", "causationId": null,
                 "payload": %s}
                """.formatted(UUID.randomUUID(), type, orderId, correlation, payload));
    }

    private String customer() {
        return TestIdentity.token(customerId, "CUSTOMER");
    }

    private Response pay() {
        return pay(order);
    }

    private Response pay(UUID orderId) {
        return given().auth().oauth2(customer()).contentType(ContentType.JSON)
                .body("{\"orderId\": \"" + orderId + "\"}").when().post("/api/v1/payments");
    }

    private void payAtProvider(Scenario scenario, int expectedStatus) {
        assertThat(payAtProvider(pay().jsonPath(), scenario).statusCode()).isEqualTo(expectedStatus);
    }

    private static Response payAtProvider(JsonPath payment, Scenario scenario) {
        return given().contentType(ContentType.JSON)
                .body("{\"clientSecret\": \"" + payment.getString("clientSecret") + "\", \"scenario\": \"" + scenario
                        + "\"}")
                .when().post(payment.getString("checkoutUrl"));
    }

    /** Waits until exactly these events were sent about the order, and returns them. */
    private List<JsonPath> awaitEvents(String... types) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(types(order)).containsExactly(types));
        return events(order);
    }

    private List<String> awaitEventTypes(String type) {
        await().atMost(Duration.ofSeconds(30)).until(() -> types(order).contains(type));
        return types(order);
    }

    private static List<String> types(UUID orderId) {
        return events(orderId).stream().map(event -> event.getString("eventType")).toList();
    }

    private static List<JsonPath> events(UUID orderId) {
        return TestKafka.values(EVENTS, orderId).stream().map(JsonPath::from).toList();
    }

    private int attempts() {
        return jdbc.sql("select attempts from payments where order_id = :order").param("order", order)
                .query(Integer.class).optional().orElse(0);
    }

    private List<String> transactions() {
        return jdbc.sql("""
                select t.type || ' ' || t.outcome from payment_transactions t join payments p on p.id = t.payment_id
                where p.order_id = :order
                """).param("order", order).query(String.class).list();
    }
}
