package com.veyra.order;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** Every path of an order after its stock was reserved. The tests play Payment and Inventory. */
class PaymentSagaIT extends OrderTestBase {

    private final UUID adminId = UUID.randomUUID();
    private final String admin = TestIdentity.token(adminId, "ADMIN");

    @Test
    void confirmsAPaidOrder() {
        UUID order = placeOrder();
        replyReserved(order);
        JsonPath initiate = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment").getFirst();
        assertThat(initiate.getInt("payload.amount.amountMinor")).isEqualTo(6500);
        assertThat(initiate.getString("payload.customerId")).isEqualTo(customerId.toString());
        assertThat(Instant.parse(initiate.getString("payload.payBefore")))
                .isBetween(Instant.now().plusSeconds(800), Instant.now().plusSeconds(900));

        UUID payment = UUID.randomUUID();
        replyInitiated(order, payment);
        awaitStatus(order, "PAYMENT_PENDING");
        replyPaid(order, payment);
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation");
        assertThat(order(order).getString("status")).isEqualTo("PAYMENT_PENDING");
        // Payment repeats its reply if it is asked again.
        awaitProcessed(replyPaid(order, payment));

        replyCommitted(order);
        awaitStatus(order, "CONFIRMED");
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation");
        JsonPath confirmed = awaitMessages(EVENTS, order, "OrderCreated", "OrderConfirmed").getLast();
        assertThat(confirmed.getString("payload.cartId")).isNotNull();
        assertThat(confirmed.getInt("payload.total.amountMinor")).isEqualTo(6500);
        assertThat(order(order).getList("history.status"))
                .containsExactly("PENDING", "INVENTORY_RESERVED", "PAYMENT_PENDING", "CONFIRMED");
        given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order)
                .then().body("sagaStep", equalTo("DONE")).body("paymentId", equalTo(payment.toString()));
    }

    /** Two topics have no common order, so the payment can succeed before its creation is known. */
    @Test
    void confirmsAnOrderWhosePaymentReplyCameLate() {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        replyPaid(order, UUID.randomUUID());
        replyCommitted(order, awaitCommitted(order));
        awaitStatus(order, "CONFIRMED");
    }

    @Test
    void refundsWhenTheStockIsLost() {
        UUID order = paidOrder();
        reply(order, "InventoryCommitFailed", """
                {"orderId": "%s", "reservationId": "%s", "unavailableSkus": ["MUG"]}
                """.formatted(order, UUID.randomUUID()));
        awaitStatus(order, "REFUND_PENDING");

        JsonPath refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast();
        assertThat(refund.getString("payload.reason")).isEqualTo("STOCK_UNAVAILABLE");
        assertThat(refund.getInt("payload.amount.amountMinor")).isEqualTo(6500);
        // The answer to another refund does not count.
        awaitProcessed(replyRefunded(order, UUID.randomUUID()));
        assertThat(order(order).getString("status")).isEqualTo("REFUND_PENDING");
        replyRefunded(order, refund.getUUID("payload.refundId"));
        awaitStatus(order, "REFUNDED");
    }

    @Test
    void failsWhenTheProviderRefusesThePayment() {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        replyPaymentFailed(order, "PROVIDER_REJECTED");
        awaitStatus(order, "FAILED");
        assertThat(awaitMessages(EVENTS, order, "OrderCreated", "OrderFailed").getLast()
                .getString("payload.reason")).isEqualTo("PAYMENT_FAILED");
        awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
    }

    @Test
    void anExpiredPaymentFailsOnlyOnceItIsClosed() {
        UUID order = payableOrder();
        // The hold ran out at Inventory. That alone does not end the order.
        awaitProcessed(replyReleased(order, "EXPIRED"));
        makeOverdue(order);
        advanceOverdue();

        List<JsonPath> commands = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "CancelPayment");
        assertThat(commands.getLast().getString("payload.reason")).isEqualTo("EXPIRED");
        // The deadline job continues the flow that the customer's request began.
        assertThat(commands.getLast().getString("correlationId")).isEqualTo(
                awaitMessages(COMMANDS, order, "ReserveInventory").getFirst().getString("correlationId"));
        assertThat(order(order).getString("status")).isEqualTo("PAYMENT_PENDING");

        replyPaymentFailed(order, "EXPIRED");
        awaitStatus(order, "FAILED");
        assertThat(awaitMessages(EVENTS, order, "OrderCreated", "OrderFailed").getLast()
                .getString("payload.reason")).isEqualTo("PAYMENT_EXPIRED");
        assertThat(awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory").getLast()
                .getString("payload.reason")).isEqualTo("PAYMENT_FAILED");
        replyReleased(order, "PAYMENT_FAILED");
        await().atMost(Duration.ofSeconds(30)).until(() -> step(order).equals("DONE"));
    }

    @Test
    void confirmsAnOrderThatWasPaidInTheLastMoment() {
        UUID order = payableOrder();
        makeOverdue(order);
        advanceOverdue();
        awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "CancelPayment");
        replyPaid(order, UUID.randomUUID());
        replyCommitted(order, awaitCommitted(order));
        awaitStatus(order, "CONFIRMED");
    }

    /** Nobody knows whether the customer has paid, so the stock must stay with the order. */
    @Test
    void neverGivesUpClosingAPayment() {
        UUID order = payableOrder();
        for (int i = 0; i < 8; i++) {
            makeOverdue(order);
            advanceOverdue();
        }
        assertThat(step(order)).isEqualTo("CLOSING_PAYMENT");
        assertThat(order(order).getString("status")).isEqualTo("PAYMENT_PENDING");
        assertThat(messages(PAYMENT_COMMANDS, order).stream()
                .filter(message -> message.getString("eventType").equals("CancelPayment"))).hasSizeGreaterThan(1);
        given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order)
                .then().body("needsAttention", equalTo(true));
        awaitMessages(COMMANDS, order, "ReserveInventory");
    }

    @Test
    void cancelsAnUnpaidOrder() {
        UUID order = payableOrder();
        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLATION_PENDING"));
        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLATION_PENDING"));
        JsonPath command = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "CancelPayment").getLast();
        assertThat(command.getString("payload.reason")).isEqualTo("ORDER_CANCELLED");
        // The stock stays until the customer can no longer pay.
        awaitMessages(COMMANDS, order, "ReserveInventory");

        replyPaymentFailed(order, "CANCELLED");
        awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
        replyReleased(order, "ORDER_CANCELLED");
        awaitStatus(order, "CANCELLED");
        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLED"));
        JsonPath event = awaitMessages(EVENTS, order, "OrderCreated", "OrderCancelled").getLast();
        assertThat(event.getString("payload.requestedBy")).isEqualTo("CUSTOMER");
        assertThat(event.getBoolean("payload.refundRequired")).isFalse();
        assertThat(event.getString("causationId")).isNotNull();
    }

    @Test
    void refundsACancelledOrderThatHadBeenPaid() {
        UUID order = payableOrder();
        cancel(order).then().statusCode(202);
        replyPaid(order, UUID.randomUUID());
        assertRefundAfterCancellation(order, "ReserveInventory", "ReleaseInventory");
    }

    @Test
    void cancelsWhileTheStockIsBeingCommitted() {
        UUID order = paidOrder();
        cancel(order).then().statusCode(202).body("status", equalTo("REFUND_PENDING"));
        awaitProcessed(replyCommitted(order));
        assertRefundAfterCancellation(order, "ReserveInventory", "CommitReservation", "ReleaseInventory");
    }

    @Test
    void cancelsAConfirmedOrder() {
        UUID order = paidOrder();
        replyCommitted(order);
        awaitStatus(order, "CONFIRMED");
        cancel(order).then().statusCode(202).body("status", equalTo("REFUND_PENDING"));

        UUID refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast()
                .getUUID("payload.refundId");
        assertThat(awaitMessages(EVENTS, order, "OrderCreated", "OrderConfirmed", "OrderCancelled").getLast()
                .getBoolean("payload.refundRequired")).isTrue();
        replyRefunded(order, refund);
        awaitStatus(order, "REFUNDED");
        assertThat(order(order).getList("history.status")).containsExactly("PENDING", "INVENTORY_RESERVED",
                "PAYMENT_PENDING", "CONFIRMED", "CANCELLATION_PENDING", "REFUND_PENDING", "REFUNDED");
        cancel(order).then().statusCode(202).body("status", equalTo("REFUNDED"));
    }

    @Test
    void cancellingWhileThePaymentSucceedsRefundsOnce() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID order = payableOrder();
            try (var thread = Executors.newSingleThreadExecutor()) {
                var cancellation = thread.submit(() -> cancel(order).statusCode());
                UUID paid = replyPaid(order, UUID.randomUUID());
                assertThat(cancellation.get()).isEqualTo(202);
                awaitProcessed(paid);
            }
            awaitStatus(order, "REFUND_PENDING");
            await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                    assertThat(messages(PAYMENT_COMMANDS, order))
                            .extracting(message -> message.getString("eventType")).containsOnlyOnce("RefundPayment"));
        }
    }

    @Test
    void anOperatorRetriesAFailedRefund() {
        UUID order = paidOrder();
        cancel(order).then().statusCode(202);
        UUID refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast()
                .getUUID("payload.refundId");
        paymentReply(order, "RefundFailed", """
                {"orderId": "%s", "paymentId": "%s", "refundId": "%s", "reason": "provider_rejected"}
                """.formatted(order, UUID.randomUUID(), refund));
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order)
                        .then().body("needsAttention", equalTo(true)));

        customer().when().post("/api/v1/admin/orders/" + order + "/retry").then().statusCode(403);
        given().auth().oauth2(admin).when().post("/api/v1/admin/orders/" + order + "/retry")
                .then().statusCode(202).body("needsAttention", equalTo(false));
        // The same refund, not a second one.
        assertThat(awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment", "RefundPayment")
                .getLast().getUUID("payload.refundId")).isEqualTo(refund);
        assertThat(auditedActions(order)).containsExactly("ORDER_STEP_RETRIED");

        replyRefunded(order, refund);
        awaitStatus(order, "REFUNDED");
        given().auth().oauth2(admin).when().post("/api/v1/admin/orders/" + order + "/retry")
                .then().statusCode(409).body("code", equalTo("NOTHING_TO_RETRY"));
    }

    @Test
    void anAdministratorRefundsOnlyADeliveredOrder() {
        UUID payment = UUID.randomUUID();
        UUID order = paidOrder(payment);
        replyCommitted(order);
        awaitStatus(order, "CONFIRMED");
        String path = "/api/v1/payments/" + payment + "/refund";
        customer().when().post(path).then().statusCode(403);
        given().auth().oauth2(admin).when().post(path)
                .then().statusCode(409).body("code", equalTo("INVALID_ORDER_STATE"));
        given().auth().oauth2(admin).when().post("/api/v1/payments/" + UUID.randomUUID() + "/refund")
                .then().statusCode(404);

        // Fulfillment, which delivers orders, does not exist yet.
        jdbc.sql("update orders set status = 'DELIVERED' where id = :order").param("order", order).update();
        for (int i = 0; i < 2; i++) {
            given().auth().oauth2(admin).when().post(path)
                    .then().statusCode(202).body("order.status", equalTo("REFUND_PENDING"));
        }
        JsonPath refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast();
        assertThat(refund.getString("payload.reason")).isEqualTo("ADMIN_REQUEST");
        assertThat(auditedActions(order)).containsExactly("ORDER_REFUNDED");
        replyRefunded(order, refund.getUUID("payload.refundId"));
        awaitStatus(order, "REFUNDED");
    }

    /** It must not be ignored: somebody paid for nothing. */
    @Test
    void aPaymentForAFailedOrderIsADeadLetterThatAnOperatorCanReplay() {
        UUID order = placeOrder();
        replyFailed(order);
        awaitStatus(order, "FAILED");
        UUID event = replyPaid(order, UUID.randomUUID());
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(PAYMENT_REPLIES + ".order.dlt", order).size() == 1);

        String path = "/api/v1/admin/dead-letters/order";
        customer().when().get(path).then().statusCode(403);
        JsonPath letters = given().auth().oauth2(admin).when().get(path).then().statusCode(200).extract().jsonPath();
        assertThat(letters.getList("eventId")).contains(event.toString());

        // The cause is repaired: the order can be paid after all.
        jdbc.sql("update orders set status = 'PAYMENT_PENDING' where id = :order").param("order", order).update();
        jdbc.sql("""
                update order_sagas set step = 'AWAITING_PAYMENT', reservation_id = :id where order_id = :order
                """).param("id", UUID.randomUUID()).param("order", order).update();
        customer().when().post(path + "/replay").then().statusCode(403);
        given().auth().oauth2(admin).when().post(path + "/replay").then().statusCode(200);
        assertThat(step(order)).isEqualTo("COMMITTING");
        assertThat(given().auth().oauth2(admin).when().get(path).jsonPath().getList("eventId"))
                .doesNotContain(event.toString());
        assertThat(jdbc.sql("select action from audit_log where actor_id = :admin").param("admin", adminId)
                .query(String.class).list()).containsExactly("DEAD_LETTERS_REPLAYED");
    }

    private void assertRefundAfterCancellation(UUID order, String... inventoryCommands) {
        awaitStatus(order, "REFUND_PENDING");
        awaitMessages(COMMANDS, order, inventoryCommands);
        assertThat(awaitMessages(EVENTS, order, "OrderCreated", "OrderCancelled").getLast()
                .getBoolean("payload.refundRequired")).isTrue();
        await().atMost(Duration.ofSeconds(30)).until(() ->
                messages(PAYMENT_COMMANDS, order).getLast().getString("eventType").equals("RefundPayment"));
        JsonPath refund = messages(PAYMENT_COMMANDS, order).getLast();
        assertThat(refund.getString("payload.reason")).isEqualTo("ORDER_CANCELLED");
        replyRefunded(order, refund.getUUID("payload.refundId"));
        awaitStatus(order, "REFUNDED");
    }

    private UUID payableOrder() {
        return payableOrder(UUID.randomUUID());
    }

    private UUID payableOrder(UUID payment) {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        replyInitiated(order, payment);
        awaitStatus(order, "PAYMENT_PENDING");
        return order;
    }

    private UUID paidOrder() {
        return paidOrder(UUID.randomUUID());
    }

    private UUID paidOrder(UUID payment) {
        UUID order = payableOrder(payment);
        replyPaid(order, payment);
        awaitCommitted(order);
        return order;
    }

    /** @return the reservation that the saga wants to commit */
    private UUID awaitCommitted(UUID order) {
        return awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation").getLast()
                .getUUID("payload.reservationId");
    }

    private List<String> auditedActions(UUID order) {
        return jdbc.sql("select action from audit_log where actor_id = :admin and target_id = :order")
                .param("admin", adminId).param("order", order).query(String.class).list();
    }

    private static UUID replyCommitted(UUID order) {
        return replyCommitted(order, UUID.randomUUID());
    }

    private static UUID replyCommitted(UUID order, UUID reservation) {
        return reply(order, "InventoryCommitted", """
                {"orderId": "%s", "reservationId": "%s", "warehouseId": "%s"}
                """.formatted(order, reservation, UUID.randomUUID()));
    }

    private static UUID replyRefunded(UUID order, UUID refund) {
        return paymentReply(order, "RefundCompleted", """
                {"orderId": "%s", "paymentId": "%s", "refundId": "%s",
                 "amount": {"amountMinor": 6500, "currency": "USD"}, "completedAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID(), refund));
    }
}
