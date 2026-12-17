package com.veyra.order;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;

import com.veyra.test.TestIdentity;
import io.restassured.path.json.JsonPath;
import io.restassured.response.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CheckoutIT extends OrderTestBase {

    @AfterEach
    void repairShop() {
        SHOP.cartStatus = 200;
        SHOP.catalogStatus = 200;
    }

    @Test
    void placesAnOrderAndAnnouncesIt() {
        Response placed = checkOut(UUID.randomUUID(), 6500);
        placed.then().statusCode(201)
                .body("status", equalTo("PENDING"))
                .body("orderNumber", startsWith("VYR-"))
                .body("total.amountMinor", equalTo(6500))
                .body("lines.sku", containsInAnyOrder("MUG", "BOTTLE"))
                .body("shippingAddress.city", equalTo("Springfield"))
                .body("history.reason", equalTo(List.of("ORDER_PLACED")));
        UUID order = UUID.fromString(placed.path("id"));

        JsonPath command = awaitMessages(COMMANDS, order, "ReserveInventory").getFirst();
        assertThat(command.<Map<String, Object>>getList("payload.lines")).containsExactlyInAnyOrder(
                Map.of("sku", "MUG", "quantity", 2), Map.of("sku", "BOTTLE", "quantity", 1));
        JsonPath event = awaitMessages(EVENTS, order, "OrderCreated").getFirst();
        assertThat(event.getString("payload.contactEmail")).isEqualTo("customer@example.com");
        // Both belong to the request that placed the order.
        assertThat(placed.header("X-Correlation-Id")).isEqualTo(event.getString("correlationId"))
                .isEqualTo(command.getString("correlationId"));
    }

    @Test
    void aLaterPriceChangeDoesNotRewriteTheOrder() {
        UUID order = placeOrder();
        SHOP.prices.put("MUG", 9900L);
        assertThat(order(order).getInt("total.amountMinor")).isEqualTo(6500);
        assertThat(order(order).getInt("lines.find { it.sku == 'MUG' }.unitPrice.amountMinor")).isEqualTo(1800);
    }

    @Test
    void fiftySimultaneousRequestsWithOneKeyPlaceOneOrder() throws Exception {
        UUID key = UUID.randomUUID();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Response>> futures = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(50)) {
            for (int i = 0; i < 50; i++) {
                futures.add(threads.submit(() -> {
                    start.await();
                    return checkOut(key, 6500);
                }));
            }
            start.countDown();
        }
        List<String> orders = new ArrayList<>();
        for (Future<Response> future : futures) {
            orders.add(future.get().then().statusCode(201).extract().path("id"));
        }

        assertThat(orders).hasSize(50).containsOnly(orders.getFirst());
        customer().when().get("/api/v1/orders").then().body("totalItems", equalTo(1));
        awaitMessages(COMMANDS, UUID.fromString(orders.getFirst()), "ReserveInventory");
    }

    @Test
    void aRepeatedRequestReturnsTheOrderEvenIfTheCartIsGone() {
        UUID key = UUID.randomUUID();
        String order = checkOut(key, 6500).path("id");
        SHOP.carts.remove(token);

        checkOut(key, 6500).then().statusCode(201).body("id", equalTo(order));
        checkOut(key, 6501).then().statusCode(422).body("code", equalTo("IDEMPOTENCY_KEY_REUSED"));
        // Another customer who happens to use the same key is not affected.
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER")).contentType("application/json")
                .header("Idempotency-Key", key).body(checkoutBody(6500)).when().post("/api/v1/orders")
                .then().statusCode(409).body("code", equalTo("CART_EMPTY"));
    }

    @Test
    void refusesWhatTheCustomerDidNotSee() {
        checkOut(UUID.randomUUID(), 1).then().statusCode(409).body("code", equalTo("PRICE_CHANGED"));
        SHOP.prices.put("MUG", 2000L);
        checkOut(UUID.randomUUID(), 6500).then().statusCode(409).body("code", equalTo("PRICE_CHANGED"));
        SHOP.prices.remove("MUG");
        checkOut(UUID.randomUUID(), 6500).then().statusCode(409).body("code", equalTo("PRODUCT_UNAVAILABLE"));
        SHOP.carts.put(token, Map.of());
        checkOut(UUID.randomUUID(), 0).then().statusCode(409).body("code", equalTo("CART_EMPTY"));

        customer().when().get("/api/v1/orders").then().statusCode(200).body("items", hasSize(0));
    }

    @Test
    void anUnavailableServiceCanBeRetriedWithTheSameKey() {
        UUID key = UUID.randomUUID();
        SHOP.cartStatus = 503;
        checkOut(key, 6500).then().statusCode(503).body("code", equalTo("CART_UNAVAILABLE"));
        SHOP.cartStatus = 200;
        SHOP.catalogStatus = 500;
        checkOut(key, 6500).then().statusCode(503).body("code", equalTo("CATALOG_UNAVAILABLE"));
        SHOP.catalogStatus = 200;
        checkOut(key, 6500).then().statusCode(201);
    }

    @Test
    void rejectsInvalidRequests() {
        customer().body(checkoutBody(6500)).when().post("/api/v1/orders").then().statusCode(400);
        customer().header("Idempotency-Key", UUID.randomUUID())
                .body(checkoutBody(6500).replace("customer@example.com", "nobody").replace("\"US\"", "\"usa\""))
                .when().post("/api/v1/orders").then().statusCode(400)
                .body("errors.field", containsInAnyOrder("contactEmail", "shippingAddress.countryCode"));
        // A client cannot name its own lines or prices.
        customer().header("Idempotency-Key", UUID.randomUUID())
                .body(checkoutBody(6500).replaceFirst("\\{", "{\"lines\": [],"))
                .when().post("/api/v1/orders").then().statusCode(400);
    }

    @Test
    void customersSeeOnlyTheirOwnOrders() {
        UUID order = placeOrder();
        String stranger = TestIdentity.token(UUID.randomUUID(), "CUSTOMER");
        given().auth().oauth2(stranger).when().get("/api/v1/orders/" + order).then().statusCode(404);
        given().auth().oauth2(stranger).when().post("/api/v1/orders/" + order + "/cancel").then().statusCode(404);
        given().auth().oauth2(stranger).when().get("/api/v1/orders").then().body("items", hasSize(0));
        given().when().get("/api/v1/orders/" + order).then().statusCode(401);
        customer().when().get("/api/v1/admin/orders").then().statusCode(403);
        assertThat(order(order).getString("status")).isEqualTo("PENDING");

        String admin = TestIdentity.token(UUID.randomUUID(), "ADMIN");
        given().auth().oauth2(admin).queryParam("customerId", customerId).queryParam("status", "PENDING")
                .when().get("/api/v1/admin/orders").then().statusCode(200)
                .body("items.id", hasItem(order.toString())).body("items[0].itemCount", equalTo(3));
        given().auth().oauth2(admin).when().get("/api/v1/admin/orders/" + order).then().statusCode(200)
                .body("customerId", equalTo(customerId.toString())).body("sagaStep", equalTo("RESERVING"))
                .body("order.id", equalTo(order.toString()));
        given().auth().oauth2(admin).when().get("/api/v1/orders").then().statusCode(403);
    }
}
