package com.veyra.catalog;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed",
        "spring.data.redis.host=localhost", "spring.data.redis.port=1",
        "spring.kafka.listener.auto-startup=false"})
class CatalogWithoutRedisIT {

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestContainers.postgres(registry);
        TestContainers.kafka(registry);
        TestIdentity.register(registry);
    }

    @Test
    void servesProductsFromTheDatabase() {
        RestAssured.port = port;
        given().when().get("/api/v1/products/0197a1c0-0000-7000-8000-00000000a001")
                .then().statusCode(200).body("name", equalTo("Stoneware Mug"));
    }
}
