package com.veyra.platform;

import java.security.SecureRandom;
import java.util.UUID;

/** Generates UUID version 7 (RFC 9562): 48 bits of time, then random bits. */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Ids() {
    }

    public static UUID next() {
        long time = System.currentTimeMillis();
        long mostSignificant = (time << 16) | 0x7000L | RANDOM.nextInt(1 << 12);
        long leastSignificant = (RANDOM.nextLong() >>> 2) | 0x8000000000000000L;
        return new UUID(mostSignificant, leastSignificant);
    }
}
