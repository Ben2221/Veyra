package com.veyra.gateway;

import java.net.InetSocketAddress;
import java.util.Set;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.cloud.gateway.filter.ratelimit.RedisRateLimiter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Limits requests per client address. If Redis is down, ordinary requests are let through,
 * because that limit protects capacity. Login and registration are refused, because that
 * limit protects accounts.
 */
@Component
public class RateLimitFilter implements GlobalFilter, Ordered {

    private static final Set<String> CREDENTIAL_PATHS =
            Set.of("/api/v1/auth/login", "/api/v1/auth/register");

    /** RedisRateLimiter allows the request and reports this value when Redis fails. */
    private static final String REDIS_FAILED = "-1";

    private final RedisRateLimiter general;
    private final RedisRateLimiter credentials;
    private final GatewayProperties properties;
    private final Problems problems;

    public RateLimitFilter(@Qualifier("generalRateLimiter") RedisRateLimiter general,
            @Qualifier("credentialRateLimiter") RedisRateLimiter credentials,
            GatewayProperties properties, Problems problems) {
        this.general = general;
        this.credentials = credentials;
        this.properties = properties;
        this.problems = problems;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        boolean strict = CREDENTIAL_PATHS.contains(exchange.getRequest().getPath().value());
        RedisRateLimiter limiter = strict ? credentials : general;
        GatewayProperties.Limit limit = strict ? properties.credentials() : properties.general();

        return limiter.isAllowed(strict ? "credentials" : "general", clientAddress(exchange)).flatMap(result -> {
            if (strict && REDIS_FAILED.equals(result.getHeaders().get(RedisRateLimiter.REMAINING_HEADER))) {
                return problems.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE",
                        "Signing in is temporarily unavailable.");
            }
            if (!result.isAllowed()) {
                int waitSeconds = Math.ceilDiv(limit.cost(), limit.perSecond());
                exchange.getResponse().getHeaders().set(HttpHeaders.RETRY_AFTER, String.valueOf(waitSeconds));
                return problems.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                        "Too many requests. Try again later.");
            }
            return chain.filter(exchange);
        });
    }

    /**
     * The address of the direct connection. X-Forwarded-For is ignored, because a client can
     * set it freely. When Nginx is added, its address must be configured as a trusted proxy.
     */
    private static String clientAddress(ServerWebExchange exchange) {
        InetSocketAddress address = exchange.getRequest().getRemoteAddress();
        return address == null ? "unknown" : address.getAddress().getHostAddress();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
