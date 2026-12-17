package com.veyra.cart;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

class DependencyOutageIT {

    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = "spring.kafka.listener.auto-startup=false")
    abstract static class Scenario {

        @Value("${local.server.port}")
        int port;

        final String token = TestIdentity.token(UUID.randomUUID(), "CUSTOMER");

        Response add() {
            RestAssured.port = port;
            return given().auth().oauth2(token).contentType(ContentType.JSON)
                    .body("{\"sku\": \"MUG-BLACK\", \"quantity\": 1}").when().post("/api/v1/cart/items");
        }
    }

    @Nested
    class CatalogFails extends Scenario {

        private static final StubCatalog CATALOG = new StubCatalog();

        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            TestContainers.redis(registry);
            TestIdentity.register(registry);
            registry.add("veyra.services.catalog", CATALOG::url);
        }

        @Test
        void stopsCallingAFailingCatalogue() {
            CATALOG.status = 500;
            for (int i = 0; i < 15; i++) {
                add().then().statusCode(503).body("code", equalTo("CATALOG_UNAVAILABLE"));
            }
            // The circuit opened after the tenth failure.
            assertThat(CATALOG.requests).hasValue(10);

            given().auth().oauth2(token).when().delete("/api/v1/cart/items/MUG-BLACK").then().statusCode(204);
        }
    }

    @Nested
    class RedisFails extends Scenario {

        private static final StubCatalog CATALOG = new StubCatalog();

        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            TestIdentity.register(registry);
            registry.add("veyra.services.catalog", CATALOG::url);
            registry.add("spring.data.redis.port", () -> 1);
        }

        @Test
        void answersUnavailable() {
            CATALOG.prices.put("MUG-BLACK", new Money(1800, "USD"));
            add().then().statusCode(503).body("code", equalTo("SERVICE_UNAVAILABLE"));
        }
    }
}
