package com.veyra.gateway;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

import com.sun.net.httpserver.HttpServer;
import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayIT {

    /** Answers every request with the headers it received. */
    private static final HttpServer BACKEND = startBackend();

    @Value("${local.server.port}")
    int port;

    @Autowired
    ReactiveStringRedisTemplate redis;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.redis(registry);
        TestIdentity.register(registry);
        registry.add("veyra.services.identity", GatewayIT::backendUrl);
        registry.add("veyra.services.inventory", GatewayIT::backendUrl);
        registry.add("veyra.services.order", GatewayIT::backendUrl);
        registry.add("veyra.services.fulfillment", GatewayIT::backendUrl);
        registry.add("veyra.services.notification", GatewayIT::backendUrl);
        registry.add("veyra.services.analytics", GatewayIT::backendUrl);
        // Nothing listens here.
        registry.add("veyra.services.payment", () -> "http://localhost:1");
        registry.add("veyra.services.catalog", () -> "http://localhost:1");
        // The tests connect from loopback, so they stand in for the frontend's Nginx.
        registry.add("veyra.gateway.trusted-proxies", () -> "127.0.0.1,::1");
    }

    @BeforeEach
    void reset() {
        RestAssured.port = port;
        redis.execute(connection -> connection.serverCommands().flushAll()).blockLast();
    }

    @Test
    void forwardsPublicRequestsAndCorrelationId() {
        String correlationId = UUID.randomUUID().toString();

        given().header("X-Correlation-Id", correlationId)
                .when().post("/api/v1/auth/login")
                .then().statusCode(200)
                .header("X-Correlation-Id", correlationId)
                .body("path", equalTo("/api/v1/auth/login"))
                .body("correlationId", equalTo(correlationId));
    }

    @Test
    void replacesAnInvalidCorrelationId() {
        given().header("X-Correlation-Id", "not-a-uuid")
                .when().post("/api/v1/auth/login")
                .then().header("X-Correlation-Id", not(equalTo("not-a-uuid")));
    }

    @Test
    void rejectsMissingAndForgedTokens() {
        given().when().get("/api/v1/account")
                .then().statusCode(401)
                .contentType("application/problem+json")
                .body("code", equalTo("UNAUTHENTICATED"))
                .body("correlationId", notNullValue());

        given().auth().oauth2(TestIdentity.forgedToken("ADMIN"))
                .when().get("/api/v1/account")
                .then().statusCode(401);
    }

    @Test
    void adminPathsNeedTheAdminRole() {
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER"))
                .when().get("/api/v1/admin/customers")
                .then().statusCode(403).body("code", equalTo("FORBIDDEN"));

        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN"))
                .when().get("/api/v1/admin/customers")
                .then().statusCode(200);
    }

    @Test
    void warehouseManagersReachOnlyWhatTheyWorkWith() {
        String manager = TestIdentity.token(UUID.randomUUID(), "WAREHOUSE_MANAGER");
        given().auth().oauth2(manager).when().get("/api/v1/admin/inventory/transfers").then().statusCode(200);
        given().auth().oauth2(manager).when().get("/api/v1/fulfillment/orders").then().statusCode(200);
        given().auth().oauth2(manager).when().get("/api/v1/admin/warehouses").then().statusCode(200);
        given().auth().oauth2(manager).when().post("/api/v1/admin/warehouses").then().statusCode(403);
        for (String path : new String[] {"customers", "analytics/revenue", "notifications"}) {
            given().auth().oauth2(manager).when().get("/api/v1/admin/" + path).then().statusCode(403);
            given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN"))
                    .when().get("/api/v1/admin/" + path).then().statusCode(200);
        }
        String customer = TestIdentity.token(UUID.randomUUID(), "CUSTOMER");
        given().auth().oauth2(customer).when().get("/api/v1/admin/inventory/transfers").then().statusCode(403);
        given().auth().oauth2(customer).when().get("/api/v1/fulfillment/orders").then().statusCode(403);
    }

    /** In this test the Order Service answers and the Payment Service does not. */
    @Test
    void sendsRefundsToTheOrderServiceAndOtherPaymentRequestsToPayment() {
        String admin = TestIdentity.token(UUID.randomUUID(), "ADMIN");
        given().auth().oauth2(admin).when().post("/api/v1/payments/" + UUID.randomUUID() + "/refund")
                .then().statusCode(200);
        given().auth().oauth2(admin).when().get("/api/v1/admin/payments").then().statusCode(503);
        given().when().get("/api/v1/payments/" + UUID.randomUUID()).then().statusCode(401);
        // A webhook has no token but must get through.
        given().when().post("/api/v1/payments/webhooks").then().statusCode(503);
    }

    @Test
    void limitsLoginAttempts() {
        for (int i = 0; i < 10; i++) {
            given().when().post("/api/v1/auth/login").then().statusCode(200);
        }
        given().when().post("/api/v1/auth/login")
                .then().statusCode(429)
                .header("Retry-After", "6")
                .body("code", equalTo("RATE_LIMITED"));
        // The limits are independent.
        given().when().post("/api/v1/auth/refresh").then().statusCode(200);
    }

    @Test
    void aTrustedProxyGivesEachOfItsClientsTheirOwnLimit() {
        for (int i = 0; i < 10; i++) {
            given().header("X-Real-IP", "198.51.100.1").when().post("/api/v1/auth/login").then().statusCode(200);
        }
        given().header("X-Real-IP", "198.51.100.1").when().post("/api/v1/auth/login").then().statusCode(429);
        given().header("X-Real-IP", "198.51.100.2").when().post("/api/v1/auth/login").then().statusCode(200);
    }

    @Test
    void reportsAnUnreachableServiceWithoutDetails() {
        given().when().get("/api/v1/products")
                .then().statusCode(503)
                .body("code", equalTo("SERVICE_UNAVAILABLE"))
                .body("detail", equalTo("A required service is unavailable. Try again shortly."));
    }

    @Test
    void unknownPathsAreNotFound() {
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "CUSTOMER"))
                .when().get("/api/v1/nothing")
                .then().statusCode(404).body("code", equalTo("NOT_FOUND"));
    }

    @Test
    void allowsOnlyConfiguredOrigins() {
        given().header("Origin", "http://localhost:5173").header("Access-Control-Request-Method", "POST")
                .when().options("/api/v1/auth/login")
                .then().statusCode(200).header("Access-Control-Allow-Origin", "http://localhost:5173");

        given().header("Origin", "https://attacker.example").header("Access-Control-Request-Method", "POST")
                .when().options("/api/v1/auth/login")
                .then().statusCode(403);
    }

    private static String backendUrl() {
        return "http://localhost:" + BACKEND.getAddress().getPort();
    }

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                String correlationId = exchange.getRequestHeaders().getFirst("X-Correlation-Id");
                byte[] body = """
                        {"path": "%s", "correlationId": "%s"}
                        """.formatted(exchange.getRequestURI().getPath(), correlationId)
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.getResponseHeaders().set("X-Correlation-Id", correlationId);
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
