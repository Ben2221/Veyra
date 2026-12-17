package com.veyra.payment.provider;

import static org.assertj.core.api.Assertions.assertThat;

import com.veyra.simulator.PaymentSimulator;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class WebhookSignatureTest {

    private static final String BODY = "{\"id\": \"evt_1\"}";
    private static final String SECRET = "secret";
    private static final Instant NOW = Instant.parse("2026-12-17T10:00:00Z");

    @Test
    void acceptsOnlyTheSignedBodyWithTheRightSecretInTime() {
        String signature = PaymentSimulator.sign(BODY, NOW, SECRET);

        assertThat(WebhookSignature.isValid(BODY, signature, SECRET, NOW.plusSeconds(299))).isTrue();
        assertThat(WebhookSignature.isValid(BODY + " ", signature, SECRET, NOW)).isFalse();
        assertThat(WebhookSignature.isValid(BODY, signature, "other", NOW)).isFalse();
        assertThat(WebhookSignature.isValid(BODY, signature, SECRET, NOW.plus(Duration.ofMinutes(6)))).isFalse();
        // The time itself is signed, so it cannot be refreshed.
        String refreshed = signature.replace("t=" + NOW.getEpochSecond(), "t=" + (NOW.getEpochSecond() + 360));
        assertThat(WebhookSignature.isValid(BODY, refreshed, SECRET, NOW.plus(Duration.ofMinutes(6)))).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "t=1", "v1=abc", "t=99999999999999999999,v1=00"})
    void rejectsMalformedSignatures(String signature) {
        assertThat(WebhookSignature.isValid(BODY, signature, SECRET, NOW)).isFalse();
    }
}
