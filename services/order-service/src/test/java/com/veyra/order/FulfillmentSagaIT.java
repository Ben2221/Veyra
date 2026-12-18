package com.veyra.order;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;

/** Every path of an order after it was confirmed. The tests play Fulfillment, Payment and Inventory. */
class FulfillmentSagaIT extends OrderTestBase {

    private final String admin = TestIdentity.token(UUID.randomUUID(), "ADMIN");

    @Test
    void shipsAndDelivers() {
        UUID warehouse = UUID.randomUUID();
        UUID order = confirmedOrder(UUID.randomUUID(), warehouse);
        JsonPath request = awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested").getFirst();
        // Not the warehouse of the first reservation, because the stock can move before payment.
        assertThat(request.getUUID("payload.warehouseId")).isEqualTo(warehouse);
        assertThat(request.getString("payload.orderNumber")).startsWith("VYR-");
        assertThat(request.getInt("payload.lines.find { it.sku == 'MUG' }.quantity")).isEqualTo(2);
        // The contract allows no null for the parts that this address does not have.
        assertThat(request.getMap("payload.shippingAddress"))
                .containsOnlyKeys("recipient", "line1", "city", "postalCode", "countryCode");
        // Picking can take days, so nobody is asked again.
        makeOverdue(order);
        advanceOverdue();

        replyStarted(order);
        awaitStatus(order, "PROCESSING");
        replyShipped(order);
        awaitStatus(order, "SHIPPED");
        assertThat(order(order).getString("shipment.carrier")).isEqualTo("Sample Carrier");
        assertThat(order(order).getString("shipment.trackingNumber")).isEqualTo("T-1");
        cancel(order).then().statusCode(409).body("code", equalTo("INVALID_ORDER_STATE"));

        // Fulfillment repeats everything if it is asked again.
        replyStarted(order);
        replyShipped(order);
        replyDelivered(order);
        awaitStatus(order, "DELIVERED");
        awaitProcessed(replyDelivered(order));
        assertThat(order(order).getList("history.status")).containsExactly("PENDING", "INVENTORY_RESERVED",
                "PAYMENT_PENDING", "CONFIRMED", "PROCESSING", "SHIPPED", "DELIVERED");
        assertThat(step(order)).isEqualTo("DONE");
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested");
        cancel(order).then().statusCode(409);
    }

    @Test
    void cancelsAnOrderThatIsBeingPicked() {
        UUID order = confirmedOrder();
        replyStarted(order);
        awaitStatus(order, "PROCESSING");
        for (int i = 0; i < 2; i++) {
            cancel(order).then().statusCode(202).body("status", equalTo("CANCELLATION_PENDING"));
        }
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested", "CancelFulfillment");
        // Until Fulfillment has answered, the order may have left, so neither goods nor money move.
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation");
        awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment");

        replyFulfillmentCancelled(order);
        awaitStatus(order, "REFUND_PENDING");
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation", "ReleaseInventory");
        UUID refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast()
                .getUUID("payload.refundId");
        awaitMessages(EVENTS, order, "OrderCreated", "OrderConfirmed", "OrderCancelled");
        // The answer to a repeated command must not cause a second refund.
        awaitProcessed(replyFulfillmentCancelled(order));
        replyRefunded(order, refund);
        awaitStatus(order, "REFUNDED");
        awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment");
    }

    @Test
    void shipsAnOrderWhoseCancellationCameTooLate() {
        UUID order = confirmedOrder();
        replyStarted(order);
        awaitStatus(order, "PROCESSING");
        cancel(order).then().statusCode(202);
        replyShipped(order);
        awaitProcessed(replyCancellationRejected(order));

        assertThat(order(order).getString("status")).isEqualTo("SHIPPED");
        assertThat(order(order).getString("shipment.trackingNumber")).isEqualTo("T-1");
        awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment");
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation");
        replyDelivered(order);
        awaitStatus(order, "DELIVERED");
    }

    /** The shipment ended in the dead letter topic, but the refusal tells enough to go on. */
    @Test
    void learnsFromARefusalThatTheOrderHasShipped() {
        UUID order = confirmedOrder();
        cancel(order).then().statusCode(202);
        replyCancellationRejected(order);
        awaitStatus(order, "SHIPPED");
        assertThat(order(order).getString("shipment")).isNull();
        replyShipped(order);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(order(order).getString("shipment.trackingNumber")).isEqualTo("T-1"));
    }

    @Test
    void cancellingWhileTheOrderShipsHasOneOutcome() throws Exception {
        for (int round = 0; round < 10; round++) {
            UUID order = confirmedOrder();
            replyStarted(order);
            awaitStatus(order, "PROCESSING");
            UUID shipped;
            int cancellation;
            try (var thread = Executors.newSingleThreadExecutor()) {
                var cancelled = thread.submit(() -> cancel(order).statusCode());
                shipped = replyShipped(order);
                cancellation = cancelled.get();
            }
            awaitProcessed(shipped);
            assertThat(cancellation).isIn(202, 409);
            if (cancellation == 202) {
                awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested", "CancelFulfillment");
                awaitProcessed(replyCancellationRejected(order));
            }
            // The goods are gone either way, so the customer keeps them and pays.
            assertThat(order(order).getString("status")).isEqualTo("SHIPPED");
            awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment");
        }
    }

    @Test
    void asksAgainIfACancellationGetsNoAnswer() {
        UUID order = confirmedOrder();
        cancel(order).then().statusCode(202);
        for (int i = 0; i < 6; i++) {
            makeOverdue(order);
            advanceOverdue();
        }
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested", "CancelFulfillment", "CancelFulfillment",
                "CancelFulfillment", "CancelFulfillment", "CancelFulfillment");
        given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order)
                .then().body("needsAttention", equalTo(true));
        assertThat(order(order).getString("status")).isEqualTo("CANCELLATION_PENDING");
        replyFulfillmentCancelled(order);
        awaitStatus(order, "REFUND_PENDING");
    }

    @Test
    void anOperatorCanRequestTheFulfillmentAgain() {
        UUID order = confirmedOrder();
        given().auth().oauth2(admin).when().post("/api/v1/admin/orders/" + order + "/retry").then().statusCode(202);
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested", "FulfillmentRequested");
    }

    /** Orders from before Phase 6 are confirmed but were never sent to a warehouse. */
    @Test
    void requestsTheFulfillmentOfAnOrderConfirmedEarlier() {
        UUID order = confirmedOrder();
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested");
        // What the migration does.
        jdbc.sql("update order_sagas set deadline_at = now(), attempts = 0 where order_id = :order")
                .param("order", order).update();
        advanceOverdue();
        advanceOverdue();
        awaitMessages(FULFILLMENT_COMMANDS, order, "FulfillmentRequested", "FulfillmentRequested");
    }

    /** Goods left for an order that ended. It must not be ignored. */
    @Test
    void aShipmentOfAFailedOrderIsADeadLetter() {
        UUID order = placeOrder();
        replyFailed(order);
        awaitStatus(order, "FAILED");
        replyShipped(order);
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(FULFILLMENT_REPLIES + ".order.dlt", order).size() == 1);
        assertThat(order(order).getString("status")).isEqualTo("FAILED");
    }

    @Test
    void anAdministratorRefundsADeliveredOrder() {
        UUID payment = UUID.randomUUID();
        UUID order = confirmedOrder(payment, UUID.randomUUID());
        replyStarted(order);
        replyShipped(order);
        replyDelivered(order);
        awaitStatus(order, "DELIVERED");
        for (int i = 0; i < 2; i++) {
            given().auth().oauth2(admin).when().post("/api/v1/payments/" + payment + "/refund")
                    .then().statusCode(202).body("order.status", equalTo("REFUND_PENDING"));
        }
        JsonPath refund = awaitMessages(PAYMENT_COMMANDS, order, "InitiatePayment", "RefundPayment").getLast();
        assertThat(refund.getString("payload.reason")).isEqualTo("ADMIN_REQUEST");
        assertThat(jdbc.sql("select action from audit_log where target_id = :order").param("order", order)
                .query(String.class).list()).containsExactly("ORDER_REFUNDED");
        replyRefunded(order, refund.getUUID("payload.refundId"));
        awaitStatus(order, "REFUNDED");
        // The customer still has the goods.
        awaitMessages(COMMANDS, order, "ReserveInventory", "CommitReservation");
        // A late repetition does not disturb an order that has ended.
        awaitProcessed(replyShipped(order));
        assertThat(order(order).getString("status")).isEqualTo("REFUNDED");
    }

    private UUID confirmedOrder() {
        return confirmedOrder(UUID.randomUUID(), UUID.randomUUID());
    }

    private UUID confirmedOrder(UUID payment, UUID warehouse) {
        UUID order = paidOrder(payment);
        replyCommitted(order, UUID.randomUUID(), warehouse);
        awaitStatus(order, "CONFIRMED");
        return order;
    }

    private static UUID replyStarted(UUID order) {
        return fulfillmentReply(order, "FulfillmentStarted", """
                {"orderId": "%s", "fulfillmentId": "%s", "warehouseId": "%s", "startedAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID()));
    }

    private static UUID replyShipped(UUID order) {
        return fulfillmentReply(order, "ShipmentCreated", """
                {"orderId": "%s", "fulfillmentId": "%s", "shipmentId": "%s", "warehouseId": "%s",
                 "carrier": "Sample Carrier", "trackingNumber": "T-1", "shippedAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()));
    }

    private static UUID replyDelivered(UUID order) {
        return fulfillmentReply(order, "ShipmentDelivered", """
                {"orderId": "%s", "shipmentId": "%s", "deliveredAt": "2026-12-17T10:00:00Z"}
                """.formatted(order, UUID.randomUUID()));
    }

    private static UUID replyCancellationRejected(UUID order) {
        return fulfillmentReply(order, "FulfillmentCancellationRejected", """
                {"orderId": "%s", "fulfillmentId": "%s", "shipmentId": "%s"}
                """.formatted(order, UUID.randomUUID(), UUID.randomUUID()));
    }
}
