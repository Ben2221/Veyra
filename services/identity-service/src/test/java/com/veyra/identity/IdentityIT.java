package com.veyra.identity;

import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;

import com.veyra.test.TestContainers;
import com.veyra.test.TestIdentity;
import io.restassured.RestAssured;
import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "veyra.identity.admin-email=admin@example.com", "veyra.identity.admin-password=" + IdentityIT.PASSWORD})
class IdentityIT {

    static final String PASSWORD = "a-long-test-passphrase";
    private static final String COOKIE = "veyra_refresh";

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcClient jdbc;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws NoSuchAlgorithmException {
        TestContainers.postgres(registry);
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(256);
        KeyPair keys = generator.generateKeyPair();
        Base64.Encoder base64 = Base64.getEncoder();
        registry.add("veyra.identity.signing-private-key",
                () -> base64.encodeToString(keys.getPrivate().getEncoded()));
        registry.add("veyra.identity.signing-public-key",
                () -> base64.encodeToString(keys.getPublic().getEncoded()));
    }

    @BeforeEach
    void setPort() {
        RestAssured.port = port;
    }

    @Test
    void registersLogsInAndReadsTheAccount() {
        String email = newEmail();
        register("  " + email.toUpperCase(java.util.Locale.ROOT).strip(), PASSWORD).then().statusCode(400);
        register(email.toUpperCase(java.util.Locale.ROOT), PASSWORD).then().statusCode(201)
                .body("email", equalTo(email))
                .body("roles", contains("CUSTOMER"))
                .body("passwordHash", nullValue());

        Response login = login(email, PASSWORD);
        login.then().statusCode(200).body("expiresIn", equalTo(600));
        assertThat(login.getHeader("Set-Cookie"))
                .contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/v1/auth");

        given().auth().oauth2(accessToken(login)).when().get("/api/v1/account")
                .then().statusCode(200).body("email", equalTo(email));
    }

    @Test
    void storesOnlyHashes() {
        String email = newEmail();
        register(email, PASSWORD);
        String refreshToken = login(email, PASSWORD).getCookie(COOKIE);

        assertThat(jdbc.sql("select password_hash from users where email = ?").param(email)
                .query(String.class).single()).startsWith("$argon2id$");
        assertThat(jdbc.sql("select count(*) from refresh_tokens where token_hash = ?").param(refreshToken)
                .query(Long.class).single()).isZero();
    }

    @Test
    void rejectsInvalidRegistrations() {
        register("not-an-email", "short").then().statusCode(400)
                .contentType("application/problem+json")
                .body("code", equalTo("VALIDATION_FAILED"))
                .body("errors.field", hasItem("email"))
                .body("errors.field", hasItem("password"))
                .body("correlationId", notNullValue());
        register(newEmail(), "Password1234").then().statusCode(400).body("code", equalTo("PASSWORD_TOO_COMMON"));

        String email = newEmail();
        register(email, PASSWORD).then().statusCode(201);
        register(email, PASSWORD).then().statusCode(409).body("code", equalTo("EMAIL_ALREADY_REGISTERED"));
    }

    @Test
    void registrationCannotChooseARole() {
        given().contentType(ContentType.JSON)
                .body("""
                        {"email": "%s", "password": "%s", "fullName": "Mallory", "roles": ["ADMIN"]}
                        """.formatted(newEmail(), PASSWORD))
                .when().post("/api/v1/auth/register")
                .then().statusCode(400);
    }

    @Test
    void simultaneousRegistrationsCreateOneAccount() throws Exception {
        String email = newEmail();
        List<Integer> statuses = together(8, () -> register(email, PASSWORD).statusCode());

        assertThat(statuses).containsOnlyOnce(201);
        assertThat(statuses.stream().filter(status -> status == 409)).hasSize(7);
    }

    @Test
    void wrongPasswordAndUnknownAccountLookTheSame() {
        String email = newEmail();
        register(email, PASSWORD);

        login(email, "wrong-passphrase-1").then().statusCode(401).body("code", equalTo("INVALID_CREDENTIALS"));
        login(newEmail(), PASSWORD).then().statusCode(401).body("code", equalTo("INVALID_CREDENTIALS"));
    }

    @Test
    void locksTheAccountAfterTenFailures() {
        String email = newEmail();
        register(email, PASSWORD);
        for (int i = 0; i < 10; i++) {
            login(email, "wrong-passphrase-1").then().statusCode(401);
        }
        login(email, PASSWORD).then().statusCode(401).body("code", equalTo("INVALID_CREDENTIALS"));

        jdbc.sql("update users set locked_until = now() - interval '1 second' where email = ?").param(email).update();
        login(email, PASSWORD).then().statusCode(200);
    }

    @Test
    void rotatesRefreshTokensAndRevokesTheSessionOnReuse() {
        String email = newEmail();
        register(email, PASSWORD);
        String first = login(email, PASSWORD).getCookie(COOKIE);

        Response rotated = refresh(first);
        rotated.then().statusCode(200);
        String second = rotated.getCookie(COOKIE);
        assertThat(second).isNotEqualTo(first);

        // Move the first token out of its grace period, as if it were replayed later.
        jdbc.sql("update refresh_tokens set replaced_at = now() - interval '1 minute' where replaced_at is not null")
                .update();

        refresh(first).then().statusCode(401).body("code", equalTo("INVALID_REFRESH_TOKEN"));
        // The legitimate token is dead too: the server cannot tell which holder is the thief.
        refresh(second).then().statusCode(401);
    }

    @Test
    void simultaneousRefreshesBothSucceed() throws Exception {
        String email = newEmail();
        register(email, PASSWORD);
        String token = login(email, PASSWORD).getCookie(COOKIE);

        assertThat(together(4, () -> refresh(token).statusCode())).containsOnly(200);
    }

    @Test
    void logoutEndsTheSession() {
        String email = newEmail();
        register(email, PASSWORD);
        String token = login(email, PASSWORD).getCookie(COOKIE);

        given().cookie(COOKIE, token).when().post("/api/v1/auth/logout").then().statusCode(204);
        refresh(token).then().statusCode(401);
        given().when().post("/api/v1/auth/refresh").then().statusCode(401);
    }

    @Test
    void changingThePasswordEndsEverySession() {
        String email = newEmail();
        register(email, PASSWORD);
        Response login = login(email, PASSWORD);
        String newPassword = "another-long-passphrase";

        changePassword(login, "wrong-passphrase-1", newPassword).then().statusCode(400)
                .body("code", equalTo("CURRENT_PASSWORD_INCORRECT"));
        changePassword(login, PASSWORD, newPassword).then().statusCode(204);

        refresh(login.getCookie(COOKIE)).then().statusCode(401);
        login(email, PASSWORD).then().statusCode(401);
        login(email, newPassword).then().statusCode(200);
    }

    @Test
    void onlyAdministratorsManageAccounts() {
        String email = newEmail();
        String userId = register(email, PASSWORD).path("id");
        String customer = accessToken(login(email, PASSWORD));
        String admin = accessToken(login("admin@example.com", PASSWORD));

        given().when().get("/api/v1/admin/customers").then().statusCode(401).body("code", equalTo("UNAUTHENTICATED"));
        given().auth().oauth2(customer).when().get("/api/v1/admin/customers")
                .then().statusCode(403).body("code", equalTo("FORBIDDEN"));
        given().auth().oauth2(admin).queryParam("search", email).when().get("/api/v1/admin/customers")
                .then().statusCode(200).body("totalItems", equalTo(1)).body("items[0].id", equalTo(userId));
        // A wildcard is ordinary text.
        given().auth().oauth2(admin).queryParam("search", "%").when().get("/api/v1/admin/customers")
                .then().statusCode(200).body("totalItems", equalTo(0));

        replaceRoles(customer, userId, "ADMIN").then().statusCode(403);
        replaceRoles(admin, userId, "WAREHOUSE_MANAGER").then().statusCode(200)
                .body("roles", contains("WAREHOUSE_MANAGER"));
        assertThat(jdbc.sql("select details ->> 'after' from audit_log where target_id = ?::uuid and action = 'ROLES_CHANGED'")
                .param(userId).query(String.class).single()).contains("WAREHOUSE_MANAGER");
    }

    @Test
    void administratorsCannotRemoveTheirOwnRole() {
        String admin = accessToken(login("admin@example.com", PASSWORD));
        String adminId = given().auth().oauth2(admin).when().get("/api/v1/account").path("id");

        replaceRoles(admin, adminId, "CUSTOMER").then().statusCode(409)
                .body("code", equalTo("CANNOT_REMOVE_OWN_ADMIN_ROLE"));
    }

    @Test
    void rejectsTokensFromAnotherIssuer() {
        given().auth().oauth2(TestIdentity.token(UUID.randomUUID(), "ADMIN"))
                .when().get("/api/v1/admin/customers").then().statusCode(401);
    }

    @Test
    void publishesOnlyThePublicKey() {
        given().when().get("/.well-known/jwks.json").then().statusCode(200)
                .body("keys[0].kty", equalTo("EC"))
                .body("keys[0].kid", notNullValue())
                .body("keys[0].d", nullValue());
    }

    @Test
    void documentsTheApi() {
        given().when().get("/v3/api-docs").then().statusCode(200)
                .body("paths.'/api/v1/auth/login'", not(nullValue()));
    }

    private static String newEmail() {
        return "user-" + UUID.randomUUID() + "@example.com";
    }

    private static Response register(String email, String password) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"email": "%s", "password": "%s", "fullName": "Test Person"}
                        """.formatted(email, password))
                .when().post("/api/v1/auth/register");
    }

    private static Response login(String email, String password) {
        return given().contentType(ContentType.JSON)
                .body("""
                        {"email": "%s", "password": "%s"}
                        """.formatted(email, password))
                .when().post("/api/v1/auth/login");
    }

    private static Response refresh(String token) {
        return given().cookie(COOKIE, token).when().post("/api/v1/auth/refresh");
    }

    private static Response changePassword(Response login, String current, String replacement) {
        return given().auth().oauth2(accessToken(login)).contentType(ContentType.JSON)
                .body("""
                        {"currentPassword": "%s", "newPassword": "%s"}
                        """.formatted(current, replacement))
                .when().put("/api/v1/account/password");
    }

    private static Response replaceRoles(String token, String userId, String role) {
        return given().auth().oauth2(token).contentType(ContentType.JSON)
                .body("""
                        {"roles": ["%s"]}
                        """.formatted(role))
                .when().put("/api/v1/admin/users/" + userId + "/roles");
    }

    private static String accessToken(Response login) {
        return login.path("accessToken");
    }

    /** Runs the action on several threads that start at the same moment. */
    private static <T> List<T> together(int threads, Callable<T> action) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(threads)) {
            var futures = java.util.stream.IntStream.range(0, threads)
                    .mapToObj(i -> executor.submit(() -> {
                        start.await();
                        return action.call();
                    }))
                    .toList();
            start.countDown();
            List<T> results = new java.util.ArrayList<>();
            for (var future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
