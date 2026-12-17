package com.veyra.inventory.stock;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.veyra.inventory.InventoryTest;
import com.veyra.inventory.reservation.Reservation.Line;
import com.veyra.inventory.reservation.ReservationService;
import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import io.restassured.specification.RequestSpecification;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;

class StockApiIT extends InventoryTest {

    private static final String EAST = "0197a1c0-0000-7000-8000-00000000e001";

    @Value("${local.server.port}")
    int port;

    @Autowired
    ReservationService reservations;

    private final UUID managerId = UUID.randomUUID();

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void showsStockBySkuAndWarehouse() {
        manager().when().get("/api/v1/inventory/LAMP-TASK").then().statusCode(200)
                .body("available", equalTo(14)).body("warehouses", hasSize(2));
        manager().when().get("/api/v1/inventory/NO-SUCH-SKU").then().statusCode(404);

        manager().queryParam("size", 2).when().get("/api/v1/warehouses/" + EAST + "/inventory")
                .then().statusCode(200).body("items", hasSize(2)).body("totalItems", equalTo(19));
        manager().when().get("/api/v1/warehouses/" + UUID.randomUUID() + "/inventory").then().statusCode(404);
    }

    @Test
    void onlyStaffMaySeeOrChangeStock() {
        String customer = TestIdentity.token(UUID.randomUUID(), "CUSTOMER");
        given().when().get("/api/v1/inventory/LAMP-TASK").then().statusCode(401);
        given().auth().oauth2(customer).when().get("/api/v1/inventory/LAMP-TASK").then().statusCode(403);
        given().auth().oauth2(customer).contentType(ContentType.JSON).header("Idempotency-Key", UUID.randomUUID())
                .body(adjustment(UUID.fromString(EAST), "LAMP-TASK", 1))
                .when().post("/api/v1/admin/inventory/adjustments").then().statusCode(403);
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN"))
                .when().get("/api/v1/inventory/LAMP-TASK").then().statusCode(200);
    }

    @Test
    void adjustsStockAndRecordsWhoDidIt() {
        UUID warehouse = warehouse();
        String sku = newSku();
        adjust(UUID.randomUUID(), adjustment(warehouse, sku, 10)).then().statusCode(200)
                .body("onHand", equalTo(10)).body("available", equalTo(10));
        adjust(UUID.randomUUID(), adjustment(warehouse, sku, -3)).then().statusCode(200).body("onHand", equalTo(7));

        assertThat(jdbc.sql("""
                select (details ->> 'before') || ' to ' || (details ->> 'after') from audit_log
                where actor_id = :actor and action = 'STOCK_ADJUSTED' order by id
                """).param("actor", managerId).query(String.class).list()).containsExactlyInAnyOrder("0 to 10", "10 to 7");
    }

    @Test
    void reservedUnitsCannotBeRemoved() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        reservations.reserve(UUID.randomUUID(), List.of(new Line(sku, 3)));

        adjust(UUID.randomUUID(), adjustment(warehouse, sku, -3)).then().statusCode(409)
                .body("code", equalTo("INSUFFICIENT_STOCK"))
                .body("detail", equalTo("Only 2 units are not reserved."));
        dispatch(UUID.randomUUID(), transfer(warehouse, warehouse(), sku, 3)).then().statusCode(409);
        adjust(UUID.randomUUID(), adjustment(warehouse, sku, -2)).then().statusCode(200)
                .body("available", equalTo(0));
    }

    @Test
    void aRepeatedAdjustmentCountsOnce() throws Exception {
        UUID warehouse = warehouse();
        String sku = newSku();
        UUID key = UUID.randomUUID();
        String body = adjustment(warehouse, sku, 10);

        assertThat(statuses(20, () -> adjust(key, body))).containsOnly(200);
        assertStock(warehouse, sku, 10, 0);
        adjust(key, adjustment(warehouse, sku, 11)).then().statusCode(422)
                .body("code", equalTo("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void aTransferMovesStockInTwoSteps() throws Exception {
        UUID source = warehouse();
        UUID target = warehouse();
        String sku = stock(source, newSku(), 10);
        UUID key = UUID.randomUUID();
        String body = transfer(source, target, sku, 4);

        dispatch(key, body).then().statusCode(201).body("status", equalTo("IN_TRANSIT"));
        dispatch(key, body).then().statusCode(201).body("id", equalTo(key.toString()));
        dispatch(key, transfer(source, target, sku, 5)).then().statusCode(422);
        assertStock(source, sku, 6, 0);
        manager().when().get("/api/v1/inventory/" + sku).then().body("onHand", equalTo(6));
        manager().queryParam("status", "IN_TRANSIT").queryParam("size", 100)
                .when().get("/api/v1/admin/inventory/transfers").then().body("items.id", hasItem(key.toString()));

        // Two people scan the same delivery.
        assertThat(statuses(10, () -> manager().when().post("/api/v1/admin/inventory/transfers/" + key + "/receive")))
                .containsOnly(200);
        assertStock(target, sku, 4, 0);
        manager().queryParam("status", "RECEIVED").queryParam("size", 100)
                .when().get("/api/v1/admin/inventory/transfers").then()
                .body("items.id", hasItem(key.toString())).body("items[0].receivedAt", notNullValue());
        manager().queryParam("status", "IN_TRANSIT").when().get("/api/v1/admin/inventory/transfers")
                .then().body("items.id", not(hasItem(key.toString())));
    }

    @Test
    void rejectsInvalidRequests() {
        UUID warehouse = warehouse();
        String valid = adjustment(warehouse, newSku(), 1);
        manager().body(valid).when().post("/api/v1/admin/inventory/adjustments").then().statusCode(400);
        adjust(UUID.randomUUID(), adjustment(warehouse, newSku(), 0)).then().statusCode(400)
                .body("code", equalTo("INVALID_QUANTITY"));
        adjust(UUID.randomUUID(), adjustment(warehouse, "bad sku", 1)).then().statusCode(400)
                .body("errors.field", contains("sku"));
        adjust(UUID.randomUUID(), adjustment(UUID.randomUUID(), newSku(), 1)).then().statusCode(404);
        adjust(UUID.randomUUID(), adjustment(warehouse, newSku(), -1)).then().statusCode(404);
        dispatch(UUID.randomUUID(), transfer(warehouse, warehouse, newSku(), 1)).then().statusCode(400)
                .body("code", equalTo("SAME_WAREHOUSE"));
        manager().when().post("/api/v1/admin/inventory/transfers/" + UUID.randomUUID() + "/receive")
                .then().statusCode(404);
    }

    private RequestSpecification manager() {
        return given().auth().oauth2(TestIdentity.token(managerId, "WAREHOUSE_MANAGER"))
                .contentType(ContentType.JSON);
    }

    private Response adjust(UUID key, String body) {
        return manager().header("Idempotency-Key", key).body(body).when().post("/api/v1/admin/inventory/adjustments");
    }

    private Response dispatch(UUID key, String body) {
        return manager().header("Idempotency-Key", key).body(body).when().post("/api/v1/admin/inventory/transfers");
    }

    private static List<Integer> statuses(int times, Supplier<Response> request) throws Exception {
        List<Future<Integer>> futures = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(times)) {
            for (int i = 0; i < times; i++) {
                futures.add(threads.submit(() -> request.get().statusCode()));
            }
        }
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get());
        }
        return statuses;
    }

    private static String adjustment(UUID warehouse, String sku, int delta) {
        return """
                {"warehouseId": "%s", "sku": "%s", "quantityDelta": %d, "reason": "COUNT_CORRECTION"}
                """.formatted(warehouse, sku, delta);
    }

    private static String transfer(UUID source, UUID target, String sku, int quantity) {
        return """
                {"sourceWarehouseId": "%s", "targetWarehouseId": "%s", "sku": "%s", "quantity": %d}
                """.formatted(source, target, sku, quantity);
    }
}
