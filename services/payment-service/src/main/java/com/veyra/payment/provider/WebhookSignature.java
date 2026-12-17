package com.veyra.payment.provider;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Checks {@code t=<seconds>,v1=<HMAC-SHA256 of "seconds.body">}. The time is signed too, so a
 * recorded request cannot be sent again much later.
 */
final class WebhookSignature {

    private static final Pattern FORMAT = Pattern.compile("t=(\\d{1,12}),v1=([0-9a-f]{64})");
    private static final Duration TOLERANCE = Duration.ofMinutes(5);

    private WebhookSignature() {
    }

    static boolean isValid(String body, String signature, String secret, Instant now) {
        Matcher parts = FORMAT.matcher(signature == null ? "" : signature);
        if (!parts.matches()) {
            return false;
        }
        Instant signedAt = Instant.ofEpochSecond(Long.parseLong(parts.group(1)));
        if (Duration.between(signedAt, now).abs().compareTo(TOLERANCE) > 0) {
            return false;
        }
        // Takes the same time wherever the first difference is, so guessing byte by byte is impossible.
        return MessageDigest.isEqual(hmac(parts.group(1) + "." + body, secret),
                HexFormat.of().parseHex(parts.group(2)));
    }

    private static byte[] hmac(String text, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
