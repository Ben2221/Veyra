package com.veyra.gateway;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param allowedOrigins browser origins that may call the API
 * @param general limit for ordinary requests, per client address
 * @param credentials limit for login and registration, per client address
 */
@ConfigurationProperties("veyra.gateway")
public record GatewayProperties(List<String> allowedOrigins, Limit general, Limit credentials) {

    /** A token bucket: it holds {@code burst} tokens, regains {@code perSecond}, and each request takes {@code cost}. */
    public record Limit(int perSecond, int burst, int cost) {
    }
}
