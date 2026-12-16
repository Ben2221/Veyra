package com.veyra.identity;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * @param signingPrivateKey Base64 PKCS#8 encoding of a P-256 private key
 * @param signingPublicKey Base64 X.509 encoding of the matching public key
 * @param rotationGrace how long a replaced refresh token still works, for simultaneous refreshes
 * @param adminEmail first administrator, created if there is none; optional
 */
@Validated
@ConfigurationProperties("veyra.identity")
public record IdentityProperties(
        @NotBlank String signingPrivateKey,
        @NotBlank String signingPublicKey,
        @NotNull Duration accessTokenLifetime,
        @NotNull Duration sessionLifetime,
        @NotNull Duration rotationGrace,
        int maxFailedLogins,
        @NotNull Duration lockDuration,
        boolean secureCookie,
        String adminEmail,
        String adminPassword) {

    /** The generated method would print the private key. */
    @Override
    public String toString() {
        return "IdentityProperties[redacted]";
    }
}
