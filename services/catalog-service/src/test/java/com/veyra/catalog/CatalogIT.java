package com.veyra.catalog;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;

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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Runs against the development seed data, so the seed script is tested too. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed", "veyra.outbox.interval=50ms",
        "veyra.messaging.retry-interval=10ms"})
class CatalogIT {

    private static final String KITCHEN = "0197a1c0-0000-7000-8000-00000000c001";
    private static final String MUG = "0197a1c0-0000-7000-8000-00000000a001";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    StringRedisTemplate redis;

    private final UUID adminId = UUID.randomUUID();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.redis(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
    }

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void anyoneCanBrowse() {
        given().when().get("/api/v1/categories").then().statusCode(200).body("slug", hasItem("kitchen"));
        given().when().get("/api/v1/products").then().statusCode(200)
                .body("totalItems", greaterThanOrEqualTo(12));
        given().when().get("/api/v1/products/" + MUG).then().statusCode(200)
                .body("name", equalTo("Stoneware Mug"))
                .body("variants.sku", contains("MUG-STONE-BLACK", "MUG-STONE-SAND"))
                .body("variants[0].price.amountMinor", equalTo(1800));
    }

    @Test
    void filtersSortsAndPages() {
        given().queryParam("category", "travel").queryParam("sort", "price,asc").when().get("/api/v1/products")
                .then().statusCode(200)
                .body("items.name", contains("Insulated Bottle", "Packing Cube Set", "Canvas Weekender"));

        given().queryParam("category", "travel").queryParam("sort", "price,asc")
                .queryParam("page", 1).queryParam("size", 2).when().get("/api/v1/products")
                .then().statusCode(200)
                .body("items.name", contains("Canvas Weekender"))
                .body("totalItems", equalTo(3)).body("totalPages", equalTo(2));

        given().queryParam("category", "travel").queryParam("minPrice", 3000).queryParam("maxPrice", 4000)
                .when().get("/api/v1/products")
                .then().statusCode(200).body("items.name", contains("Packing Cube Set"));
    }

    @Test
    void searchesTextAndSku() {
        // "mugs" matches "mug", and a hit in the name ranks above one in the description.
        given().queryParam("q", "mugs").when().get("/api/v1/products/search")
                .then().statusCode(200).body("items[0].name", equalTo("Stoneware Mug"));
        given().queryParam("q", "bottle-750").when().get("/api/v1/products/search")
                .then().statusCode(200).body("items.name", hasItem("Insulated Bottle"));
        given().queryParam("q", "xylophone").when().get("/api/v1/products/search")
                .then().statusCode(200).body("items", hasSize(0)).body("totalPages", equalTo(0));
        // Characters with a meaning in SQL or in search syntax are only text.
        given().queryParam("q", "'; drop table products; -- & | !").when().get("/api/v1/products/search")
                .then().statusCode(200);
    }

    @Test
    void rejectsInvalidParameters() {
        given().queryParam("sort", "passwordHash").when().get("/api/v1/products")
                .then().statusCode(400).body("code", equalTo("INVALID_SORT"));
        given().queryParam("size", 1000).when().get("/api/v1/products")
                .then().statusCode(400).body("code", equalTo("VALIDATION_FAILED"))
                .body("errors.field", contains("size"));
        given().when().get("/api/v1/products/not-a-uuid").then().statusCode(400);
        given().when().get("/api/v1/products/" + UUID.randomUUID())
                .then().statusCode(404).body("code", equalTo("NOT_FOUND"));
    }

    @Test
    void onlyAdministratorsChangeTheCatalogue() {
        String body = product(null, newSku(), "ACTIVE", 1000);

        given().contentType(ContentType.JSON).body(body).when().post("/api/v1/admin/products")
                .then().statusCode(401);
        for (String role : List.of("CUSTOMER", "WAREHOUSE_MANAGER")) {
            given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), role)).contentType(ContentType.JSON).body(body)
                    .when().post("/api/v1/admin/products").then().statusCode(403);
        }
    }

    @Test
    void rejectsTokensThatAreNotMeantForVeyra() {
        for (String token : List.of(
                TestIdentity.expiredToken("ADMIN"),
                TestIdentity.forgedToken("ADMIN"),
                TestIdentity.tokenForAudience("another-api", "ADMIN"),
                TestIdentity.tokenFromIssuer("https://attacker.example", "ADMIN"))) {
            given().auth().oauth2(token).when().get("/api/v1/admin/products")
                    .then().statusCode(401).body("code", equalTo("UNAUTHENTICATED"));
        }
        given().auth().oauth2(TestIdentity.token(adminId, "ADMIN")).when().get("/api/v1/admin/products")
                .then().statusCode(200);
    }

    @Test
    void draftsAreVisibleOnlyToAdministrators() {
        String id = create(product(null, newSku(), "DRAFT", 1000)).path("id");

        given().when().get("/api/v1/products/" + id).then().statusCode(404);
        given().queryParam("size", 100).when().get("/api/v1/products").then().body("items.id", not(hasItem(id)));
        admin().when().get("/api/v1/admin/products/" + id).then().statusCode(200);
        admin().queryParam("status", "DRAFT").when().get("/api/v1/admin/products")
                .then().statusCode(200).body("items.id", hasItem(id));
    }

    @Test
    void aPriceChangeIsVisibleImmediatelyAndAudited() {
        String sku = newSku();
        Response created = create(product(null, sku, "ACTIVE", 1000));
        String id = created.path("id");
        assertPrice(id, 1000);
        assertThat(redis.hasKey("catalog:product:v2:" + id)).isTrue();

        update(id, product(version(created), sku, "ACTIVE", 1250)).then().statusCode(200);

        assertPrice(id, 1250);
        assertThat(jdbc.sql("""
                select (details -> 'before' -> 'prices' ->> :sku) || ' to ' || (details -> 'after' -> 'prices' ->> :sku)
                from audit_log where target_id = :id and actor_id = :actor and action = 'PRODUCT_UPDATED'
                """).param("sku", sku).param("id", UUID.fromString(id)).param("actor", adminId)
                .query(String.class).single()).isEqualTo("1000 to 1250");
    }

    @Test
    void offersOnlyWhatIsForSaleAtTheCurrentPrice() {
        String active = newSku();
        String draft = newSku();
        Response created = create(product(null, active, "ACTIVE", 1000));
        create(product(null, draft, "DRAFT", 1000));
        assertPrice(created.path("id"), 1000);
        update(created.path("id"), product(version(created), active, "ACTIVE", 1250)).then().statusCode(200);

        given().queryParam("sku", active, draft, "NO-SUCH-SKU").when().get("/api/v1/variants")
                .then().statusCode(200)
                .body("sku", contains(active))
                .body("[0].productName", equalTo("Test product"))
                .body("[0].price.amountMinor", equalTo(1250))
                .body("[0].imageUrl", equalTo("/images/test.jpg"));
        given().when().get("/api/v1/variants").then().statusCode(400);
    }

    @Test
    void aStaleUpdateIsRejected() {
        String sku = newSku();
        Response created = create(product(null, sku, "ACTIVE", 1000));
        String id = created.path("id");
        update(id, product(version(created), sku, "ACTIVE", 1100)).then().statusCode(200);

        update(id, product(version(created), sku, "ACTIVE", 900)).then().statusCode(409)
                .body("code", equalTo("VERSION_CONFLICT"));
        assertPrice(id, 1100);
    }

    @Test
    void archivedProductsDisappearFromTheStorefront() {
        String id = create(product(null, newSku(), "ACTIVE", 1000)).path("id");
        assertPrice(id, 1000);

        admin().when().delete("/api/v1/admin/products/" + id).then().statusCode(204);
        admin().when().delete("/api/v1/admin/products/" + id).then().statusCode(204);

        given().when().get("/api/v1/products/" + id).then().statusCode(404);
        admin().when().get("/api/v1/admin/products/" + id).then().body("status", equalTo("ARCHIVED"));
    }

    @Test
    void rejectsInvalidProducts() {
        admin().body(product(null, "MUG-STONE-BLACK", "ACTIVE", 1000)).when().post("/api/v1/admin/products")
                .then().statusCode(409).body("code", equalTo("SKU_ALREADY_EXISTS"));
        admin().body(product(null, "lower case", "ACTIVE", -1)).when().post("/api/v1/admin/products")
                .then().statusCode(400).body("code", equalTo("VALIDATION_FAILED"))
                .body("errors.field", hasItem("variants[0].sku"))
                .body("errors.field", hasItem("variants[0].priceMinor"));
        admin().body("{ not json").when().post("/api/v1/admin/products").then().statusCode(400);
        admin().body(product(null, newSku(), "ACTIVE", 1000).replace("/images/test.jpg", "javascript:alert(1)"))
                .when().post("/api/v1/admin/products").then().statusCode(400);
    }

    @Test
    void managesCategories() {
        String slug = "test-" + UUID.randomUUID();
        String body = """
                {"name": "Test", "slug": "%s"}
                """.formatted(slug);
        String id = admin().body(body).when().post("/api/v1/admin/categories").then().statusCode(201)
                .extract().path("id");
        admin().body(body).when().post("/api/v1/admin/categories").then().statusCode(409)
                .body("code", equalTo("SLUG_ALREADY_EXISTS"));
        admin().body(body.replace("\"Test\"", "\"Renamed\"")).when().put("/api/v1/admin/categories/" + id)
                .then().statusCode(200).body("name", equalTo("Renamed"));
        admin().when().delete("/api/v1/admin/categories/" + id).then().statusCode(204);

        admin().when().delete("/api/v1/admin/categories/" + KITCHEN).then().statusCode(409)
                .body("code", equalTo("CATEGORY_IN_USE"));
    }

    @Test
    void announcesEveryChangeWithTheFullState() {
        String sku = newSku();
        Response created = create(product(null, sku, "ACTIVE", 1000));
        String id = created.path("id");
        update(id, product(version(created), sku, "ACTIVE", 1250)).then().statusCode(200);
        admin().when().delete("/api/v1/admin/products/" + id).then().statusCode(204);
        // Changes nothing, so it must not be announced.
        admin().when().delete("/api/v1/admin/products/" + id).then().statusCode(204);

        await().atMost(Duration.ofSeconds(30)).until(() ->
                TestKafka.values("veyra.catalog.events", id).size() == 3);
        List<JsonPath> events = TestKafka.values("veyra.catalog.events", id).stream().map(JsonPath::from).toList();
        assertThat(events).extracting(event -> event.getString("eventType"))
                .containsExactly("ProductCreated", "ProductUpdated", "ProductUpdated");
        assertThat(events).extracting(event -> event.getInt("payload.version")).containsExactly(0, 1, 2);
        assertThat(events).extracting(event -> event.getString("payload.status"))
                .containsExactly("ACTIVE", "ACTIVE", "ARCHIVED");
        assertThat(events).extracting(event -> event.getInt("payload.variants[0].price.amountMinor"))
                .containsExactly(1000, 1250, 1250);
    }

    @Test
    void showsWhetherAProductIsInStock() {
        String sku = newSku();
        String id = create(product(null, sku, "ACTIVE", 1000)).path("id");
        assertStock(id, "OUT_OF_STOCK");
        given().queryParam("q", sku).when().get("/api/v1/products/search")
                .then().body("items[0].inStock", equalTo(false));

        UUID east = UUID.randomUUID();
        UUID west = UUID.randomUUID();
        // Not the sum: an order for 7 units could not be filled by one warehouse.
        stockLevel(east, sku, 4, 1);
        stockLevel(west, sku, 3, 1);
        awaitStock(id, "LOW_STOCK");
        stockLevel(east, sku, 20, 3);
        awaitStock(id, "IN_STOCK");

        // Arrives late, so it is older than what is known.
        stockLevel(east, sku, 0, 2);
        stockLevel(west, sku, 2, 2);
        await().atMost(Duration.ofSeconds(30)).until(() -> jdbc.sql(
                "select available from availability_ref where warehouse_id = :west and sku = :sku")
                .param("west", west).param("sku", sku).query(Integer.class).single() == 2);
        assertStock(id, "IN_STOCK");
        given().queryParam("sku", sku).when().get("/api/v1/variants").then().body("[0].stock", equalTo("IN_STOCK"));
        given().queryParam("q", sku).when().get("/api/v1/products/search")
                .then().body("items[0].inStock", equalTo(true));
    }

    private static void stockLevel(UUID warehouse, String sku, int available, int version) {
        TestKafka.send("veyra.inventory.stock.events", sku, """
                {"eventId": "%1$s", "eventType": "StockLevelChanged", "eventVersion": 1, "aggregateId": "%1$s",
                 "occurredAt": "2026-12-17T10:00:00Z", "correlationId": "%1$s", "causationId": null,
                 "payload": {"stockItemId": "%1$s", "sku": "%2$s", "warehouseId": "%3$s", "onHand": %4$d,
                             "reserved": 0, "available": %4$d, "stockVersion": %5$d}}
                """.formatted(UUID.randomUUID(), sku, warehouse, available, version));
    }

    private static void awaitStock(String id, String status) {
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertStock(id, status));
    }

    private static void assertStock(String id, String status) {
        given().when().get("/api/v1/products/" + id).then().statusCode(200)
                .body("variants[0].stock", equalTo(status));
    }

    private RequestSpecification admin() {
        return given().auth().oauth2(TestIdentity.token(adminId, "ADMIN")).contentType(ContentType.JSON);
    }

    private Response create(String body) {
        Response response = admin().body(body).when().post("/api/v1/admin/products");
        response.then().statusCode(201);
        return response;
    }

    private Response update(String id, String body) {
        return admin().body(body).when().put("/api/v1/admin/products/" + id);
    }

    private static void assertPrice(String id, int amountMinor) {
        given().when().get("/api/v1/products/" + id).then().statusCode(200)
                .body("variants[0].price.amountMinor", equalTo(amountMinor));
    }

    private static Integer version(Response product) {
        return product.path("version");
    }

    private static String newSku() {
        return "TEST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
    }

    private static String product(Integer version, String sku, String status, long price) {
        return """
                {"version": %s, "categoryId": "%s", "name": "Test product", "description": "For tests",
                 "status": "%s", "currency": "USD",
                 "variants": [{"sku": "%s", "name": "Standard", "priceMinor": %d}],
                 "images": [{"url": "/images/test.jpg", "altText": "Test"}]}
                """.formatted(version, KITCHEN, status, sku, price);
    }
}
