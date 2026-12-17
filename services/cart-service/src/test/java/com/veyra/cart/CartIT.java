package com.veyra.cart;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import com.veyra.test.TestKafka;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CartIT {

    private static final StubCatalog CATALOG = new StubCatalog();

    @Value("${local.server.port}")
    int port;

    @Autowired
    StringRedisTemplate redis;

    private final UUID customerId = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.redis(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
        registry.add("veyra.services.catalog", CATALOG::url);
    }

    @BeforeEach
    void reset() {
        RestAssured.port = port;
        CATALOG.prices.clear();
        CATALOG.prices.put("MUG-BLACK", new Money(1800, "USD"));
        CATALOG.prices.put("BOTTLE-500", new Money(2900, "USD"));
    }

    @Test
    void startsEmpty() {
        customer().when().get("/api/v1/cart").then().statusCode(200)
                .body("id", nullValue()).body("items", hasSize(0)).body("subtotal", nullValue());
    }

    @Test
    void addsChangesAndRemovesItems() {
        add("MUG-BLACK", 2).then().statusCode(200)
                .body("items[0].productName", equalTo("Mug"))
                .body("items[0].stock", equalTo("LOW_STOCK"))
                .body("items[0].lineTotal.amountMinor", equalTo(3600));
        // The same SKU again increases the quantity instead of adding a line.
        add("MUG-BLACK", 1).then().statusCode(200).body("items", hasSize(1)).body("items[0].quantity", equalTo(3));
        add("BOTTLE-500", 1).then().statusCode(200)
                .body("items.sku", contains("MUG-BLACK", "BOTTLE-500"))
                .body("subtotal.amountMinor", equalTo(3 * 1800 + 2900));

        setQuantity("MUG-BLACK", 1).then().statusCode(200).body("subtotal.amountMinor", equalTo(1800 + 2900));
        setQuantity("NOT-IN-CART", 1).then().statusCode(404);

        remove("MUG-BLACK");
        remove("MUG-BLACK");
        customer().when().get("/api/v1/cart").then().body("items.sku", contains("BOTTLE-500"));
    }

    @Test
    void aNewCartGetsANewId() {
        String first = add("MUG-BLACK", 1).path("id");
        assertThat(add("BOTTLE-500", 1).<String>path("id")).isEqualTo(first);
        remove("MUG-BLACK");
        remove("BOTTLE-500");
        assertThat(redis.hasKey("cart:v1:" + customerId)).isFalse();

        add("MUG-BLACK", 1).then().body("id", not(equalTo(first)));
    }

    @Test
    void reportsAPriceChangeUntilTheCustomerAcceptsIt() {
        add("MUG-BLACK", 2);
        CATALOG.prices.put("MUG-BLACK", new Money(2000, "USD"));

        customer().when().get("/api/v1/cart").then().statusCode(200)
                .body("items[0].priceChanged", equalTo(true))
                .body("items[0].priceWhenAdded.amountMinor", equalTo(1800))
                .body("items[0].unitPrice.amountMinor", equalTo(2000))
                .body("subtotal.amountMinor", equalTo(4000));

        setQuantity("MUG-BLACK", 2).then().statusCode(200).body("items[0].priceChanged", equalTo(false));
    }

    @Test
    void rejectsPricesSentByTheClient() {
        customer().body("""
                {"sku": "MUG-BLACK", "quantity": 1, "price": 1}
                """).when().post("/api/v1/cart/items").then().statusCode(400);
        customer().when().get("/api/v1/cart").then().body("items", hasSize(0));
    }

    @Test
    void keepsButDoesNotCountItemsThatAreNoLongerSold() {
        add("MUG-BLACK", 1);
        add("BOTTLE-500", 1);
        CATALOG.prices.remove("MUG-BLACK");

        customer().when().get("/api/v1/cart").then().statusCode(200)
                .body("items[0].available", equalTo(false))
                .body("items[0].unitPrice", nullValue())
                .body("subtotal.amountMinor", equalTo(2900));
        setQuantity("MUG-BLACK", 2).then().statusCode(409).body("code", equalTo("PRODUCT_UNAVAILABLE"));
        add("MUG-BLACK", 1).then().statusCode(404);
    }

    @Test
    void enforcesLimits() {
        add("MUG-BLACK", 99).then().statusCode(200);
        add("MUG-BLACK", 1).then().statusCode(409).body("code", equalTo("QUANTITY_LIMIT"));
        for (int quantity : List.of(0, -1, 100)) {
            add("MUG-BLACK", quantity).then().statusCode(400).body("errors.field", contains("quantity"));
        }
        add("not a sku", 1).then().statusCode(400).body("errors.field", contains("sku"));

        CATALOG.prices.put("KIMONO", new Money(9000, "JPY"));
        add("KIMONO", 1).then().statusCode(409).body("code", equalTo("CURRENCY_MISMATCH"));

        for (int i = 1; i < CartStore.MAX_ITEMS; i++) {
            CATALOG.prices.put("FILLER-" + i, new Money(100, "USD"));
            add("FILLER-" + i, 1).then().statusCode(200);
        }
        add("BOTTLE-500", 1).then().statusCode(409).body("code", equalTo("CART_FULL"));
    }

    @Test
    void customersSeeOnlyTheirOwnCart() {
        add("MUG-BLACK", 1);

        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER")).when().get("/api/v1/cart")
                .then().statusCode(200).body("items", hasSize(0));
        given().when().get("/api/v1/cart").then().statusCode(401);
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "WAREHOUSE_MANAGER")).when().get("/api/v1/cart")
                .then().statusCode(403);
    }

    @Test
    void simultaneousAddsAreAllCounted() throws Exception {
        String token = TestIdentity.token(customerId, "CUSTOMER");
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> statuses = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(20)) {
            for (int i = 0; i < 100; i++) {
                statuses.add(threads.submit(() -> {
                    start.await();
                    return given().auth().oauth2(token).contentType(ContentType.JSON).body(item("MUG-BLACK", 1))
                            .when().post("/api/v1/cart/items").statusCode();
                }));
            }
            start.countDown();
        }
        List<Integer> results = new ArrayList<>();
        for (Future<Integer> status : statuses) {
            results.add(status.get());
        }
        // 99 is the limit, so exactly one of 100 is refused.
        assertThat(results).filteredOn(status -> status == 200).hasSize(99);
        assertThat(results).filteredOn(status -> status == 409).hasSize(1);
        customer().when().get("/api/v1/cart").then().body("items[0].quantity", equalTo(99));
    }

    @Test
    void everyChangeRenewsTheLifetime() {
        String key = "cart:v1:" + customerId;
        add("MUG-BLACK", 1);
        add("BOTTLE-500", 1);
        assertThat(redis.getExpire(key, TimeUnit.DAYS)).isBetween(29L, 30L);

        redis.expire(key, Duration.ofHours(1));
        setQuantity("MUG-BLACK", 2);
        assertThat(redis.getExpire(key, TimeUnit.DAYS)).isBetween(29L, 30L);

        redis.expire(key, Duration.ofHours(1));
        remove("MUG-BLACK");
        assertThat(redis.getExpire(key, TimeUnit.DAYS)).isBetween(29L, 30L);
    }

    @Test
    void deletesTheCartWhenItsOrderIsConfirmed() {
        String ordered = add("MUG-BLACK", 1).path("id");

        // An event about another cart of the same customer arrives first and must change nothing.
        confirmOrder(UUID.randomUUID().toString());
        confirmOrder(ordered);

        await().atMost(Duration.ofSeconds(30)).until(() -> !redis.hasKey("cart:v1:" + customerId));
        String next = add("BOTTLE-500", 1).path("id");
        confirmOrder(ordered);
        String last = UUID.randomUUID().toString();
        confirmOrderOf(UUID.fromString(last), last);
        customer().when().get("/api/v1/cart").then().body("id", equalTo(next)).body("items", hasSize(1));
    }

    private void confirmOrder(String cartId) {
        confirmOrderOf(customerId, cartId);
    }

    private static void confirmOrderOf(UUID customer, String cartId) {
        UUID order = UUID.randomUUID();
        TestKafka.send("veyra.order.events", customer, """
                {"eventId": "%1$s", "eventType": "OrderConfirmed", "eventVersion": 1, "aggregateId": "%1$s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%1$s", "causationId": null,
                 "payload": {"orderId": "%1$s", "customerId": "%2$s", "cartId": "%3$s",
                             "total": {"amountMinor": 1800, "currency": "USD"},
                             "confirmedAt": "2026-12-17T10:00:00Z"}}
                """.formatted(order, customer, cartId));
    }

    private RequestSpecification customer() {
        return given().auth().oauth2(TestIdentity.token(customerId, "CUSTOMER")).contentType(ContentType.JSON);
    }

    private Response add(String sku, int quantity) {
        return customer().body(item(sku, quantity)).when().post("/api/v1/cart/items");
    }

    private Response setQuantity(String sku, int quantity) {
        return customer().body("{\"quantity\": " + quantity + "}").when().put("/api/v1/cart/items/" + sku);
    }

    private void remove(String sku) {
        customer().when().delete("/api/v1/cart/items/" + sku).then().statusCode(204);
    }

    private static String item(String sku, int quantity) {
        return """
                {"sku": "%s", "quantity": %d}
                """.formatted(sku, quantity);
    }
}
