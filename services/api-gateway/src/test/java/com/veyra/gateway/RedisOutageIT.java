package com.veyra.gateway;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.equalTo;

import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.host=localhost", "spring.data.redis.port=1",
        "veyra.services.identity=http://localhost:1", "veyra.services.catalog=http://localhost:1"})
class RedisOutageIT {

    @Value("${local.server.port}")
    int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        TestIdentity.register(registry);
    }

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void refusesLoginButLetsOtherRequestsThrough() {
        given().when().post("/api/v1/auth/login")
                .then().statusCode(503).body("detail", equalTo("Signing in is temporarily unavailable."));

        // This request passes the limiter and fails only because the test has no catalogue.
        given().when().get("/api/v1/products")
                .then().statusCode(503)
                .body("detail", equalTo("A required service is unavailable. Try again shortly."));
    }
}
