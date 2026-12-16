package com.veyra.test;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Stands in for the Identity Service. It serves a key set over HTTP, so the service under
 * test verifies tokens with its real configuration.
 */
public final class TestIdentity {

    public static final String ISSUER = "https://veyra.example";
    public static final String AUDIENCE = "veyra-api";

    private static final ECKey KEY = newKey();
    private static final HttpServer SERVER = startServer();

    private TestIdentity() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://localhost:" + SERVER.getAddress().getPort() + "/jwks");
    }

    public static String token(UUID userId, String... roles) {
        return sign(KEY, ISSUER, AUDIENCE, userId, Duration.ofMinutes(5), roles);
    }

    public static String expiredToken(String... roles) {
        // Well beyond the clock skew that the decoder tolerates.
        return sign(KEY, ISSUER, AUDIENCE, UUID.randomUUID(), Duration.ofMinutes(-10), roles);
    }

    public static String tokenForAudience(String audience, String... roles) {
        return sign(KEY, ISSUER, audience, UUID.randomUUID(), Duration.ofMinutes(5), roles);
    }

    public static String tokenFromIssuer(String issuer, String... roles) {
        return sign(KEY, issuer, AUDIENCE, UUID.randomUUID(), Duration.ofMinutes(5), roles);
    }

    /** A token with valid claims, signed by a key that Identity does not publish. */
    public static String forgedToken(String... roles) {
        return sign(newKey(), ISSUER, AUDIENCE, UUID.randomUUID(), Duration.ofMinutes(5), roles);
    }

    private static String sign(ECKey key, String issuer, String audience, UUID userId, Duration validity,
            String... roles) {
        Instant expiresAt = Instant.now().plus(validity);
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(userId.toString())
                .issueTime(Date.from(expiresAt.minus(Duration.ofMinutes(10))))
                .expirationTime(Date.from(expiresAt))
                .claim("roles", List.of(roles))
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(key.getKeyID()).build(), claims);
        try {
            jwt.sign(new ECDSASigner(key));
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
        return jwt.serialize();
    }

    private static ECKey newKey() {
        try {
            return new ECKeyGenerator(Curve.P_256).keyID(UUID.randomUUID().toString()).generate();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startServer() {
        try {
            byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/jwks", exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (var out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
