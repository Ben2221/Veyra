package com.veyra.order;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.order.application.OrderSagaService;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.path.json.JsonPath;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class OrderSagaIT extends OrderTestBase {

    @Autowired
    OrderSagaService saga;

    @Test
    void reservesStock() {
        UUID order = placeOrder();
        UUID eventId = replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");

        // The same reply to a command that was sent twice, so it has a new event ID.
        awaitProcessed(replyReserved(order));
        assertThat(order(order).getList("history.status")).containsExactly("PENDING", "INVENTORY_RESERVED");
        assertThat(jdbc.sql("""
                select caused_by_event_id from order_status_history
                where order_id = :order and to_status = 'INVENTORY_RESERVED'
                """).param("order", order).query(UUID.class).single()).isEqualTo(eventId);
    }

    @Test
    void failsWithoutStock() {
        UUID order = placeOrder();
        replyFailed(order);

        awaitStatus(order, "FAILED");
        List<JsonPath> events = awaitMessages(EVENTS, order, "OrderCreated", "OrderFailed");
        assertThat(events.getLast().getString("payload.reason")).isEqualTo("INVENTORY_UNAVAILABLE");
        cancel(order).then().statusCode(409).body("code", equalTo("INVALID_ORDER_STATE"));
    }

    @Test
    void cancelsOnlyOnceTheStockIsReleased() {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");

        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLATION_PENDING"));
        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLATION_PENDING"));
        awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");

        replyReleased(order, "ORDER_CANCELLED");
        awaitStatus(order, "CANCELLED");
        cancel(order).then().statusCode(202).body("status", equalTo("CANCELLED"));
        JsonPath event = awaitMessages(EVENTS, order, "OrderCreated", "OrderCancelled").getLast();
        assertThat(event.getString("payload.requestedBy")).isEqualTo("CUSTOMER");
        assertThat(event.getString("causationId")).isNotNull();
    }

    /** The reservation was still on its way when the customer cancelled. */
    @Test
    void aReservationDoesNotUndoACancellation() {
        UUID order = placeOrder();
        cancel(order).then().statusCode(202);

        awaitProcessed(replyReserved(order));
        assertThat(order(order).getString("status")).isEqualTo("CANCELLATION_PENDING");
        replyReleased(order, "ORDER_CANCELLED");
        awaitStatus(order, "CANCELLED");
        awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
    }

    @Test
    void cancellingWhileTheReplyArrivesHasOneOutcome() throws Exception {
        for (int round = 0; round < 20; round++) {
            UUID order = placeOrder();
            UUID eventId;
            try (var thread = Executors.newSingleThreadExecutor()) {
                var cancellation = thread.submit(() -> cancel(order).statusCode());
                eventId = replyReserved(order);
                assertThat(cancellation.get()).isEqualTo(202);
            }
            awaitProcessed(eventId);
            assertThat(order(order).getString("status")).isEqualTo("CANCELLATION_PENDING");
            awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
        }
    }

    @Test
    void anUnpaidOrderFailsAndReturnsItsStock() {
        UUID order = placeOrder();
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        // The hold ran out at Inventory. That alone does not end the order.
        replyReleased(order, "EXPIRED");

        makeOverdue(order);
        advanceOverdue();

        assertThat(order(order).getString("status")).isEqualTo("FAILED");
        assertThat(awaitMessages(EVENTS, order, "OrderCreated", "OrderFailed").getLast()
                .getString("payload.reason")).isEqualTo("PAYMENT_EXPIRED");
        List<JsonPath> commands = awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
        assertThat(commands.getLast().getString("payload.reason")).isEqualTo("PAYMENT_FAILED");
        // The deadline job continues the flow that the customer's request began.
        assertThat(commands.getLast().getString("correlationId"))
                .isEqualTo(commands.getFirst().getString("correlationId"));

        replyReleased(order, "PAYMENT_FAILED");
        await().atMost(Duration.ofSeconds(30)).until(() -> step(order).equals("DONE"));
        assertThat(order(order).getString("status")).isEqualTo("FAILED");
    }

    @Test
    void asksAgainFiveTimesAndThenForHelp() {
        UUID order = placeOrder();
        for (int i = 0; i < 6; i++) {
            makeOverdue(order);
            advanceOverdue();
        }

        List<JsonPath> commands = awaitMessages(COMMANDS, order, "ReserveInventory", "ReserveInventory",
                "ReserveInventory", "ReserveInventory", "ReserveInventory");
        // New event IDs, or Inventory would skip the repeated commands.
        assertThat(commands).extracting(command -> command.getString("eventId")).doesNotHaveDuplicates();
        String admin = TestIdentity.token(UUID.randomUUID(), "ADMIN");
        given().auth().oauth2(admin).queryParam("needsAttention", true).queryParam("customerId", customerId)
                .when().get("/api/v1/admin/orders").then().body("totalItems", equalTo(1));

        // Inventory is back.
        replyReserved(order);
        awaitStatus(order, "INVENTORY_RESERVED");
        given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order)
                .then().body("needsAttention", equalTo(false));
    }

    /** The first command failed, but the repeated one found new stock. */
    @Test
    void returnsStockThatIsReservedForAFailedOrder() {
        UUID order = placeOrder();
        replyFailed(order);
        awaitStatus(order, "FAILED");

        replyReserved(order);
        awaitMessages(COMMANDS, order, "ReserveInventory", "ReleaseInventory");
        assertThat(order(order).getString("status")).isEqualTo("FAILED");
    }

    @Test
    void aReplyAboutAnUnknownOrderIsADeadLetter() {
        UUID unknown = UUID.randomUUID();
        replyReserved(unknown);
        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values(REPLIES + ".order.dlt", unknown).size() == 1);
    }

    private void makeOverdue(UUID order) {
        jdbc.sql("""
                update order_sagas set deadline_at = now() - interval '1 second'
                where order_id = :order and deadline_at is not null
                """).param("order", order).update();
    }

    private void advanceOverdue() {
        while (saga.advanceNextOverdue()) {
            // Each call handles one.
        }
    }

    private String step(UUID order) {
        return jdbc.sql("select step from order_sagas where order_id = :order").param("order", order)
                .query(String.class).single();
    }
}
