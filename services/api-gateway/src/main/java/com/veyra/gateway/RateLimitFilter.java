package com.veyra.gateway;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Set;
import java.util.regex.Pattern;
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

    /** Set by a trusted proxy to the address of its own client. */
    static final String REAL_IP = "X-Real-IP";

    /** Only the characters of an IPv4 or IPv6 address, so that a header cannot become a long key. */
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final RedisRateLimiter general;
    private final RedisRateLimiter credentials;
    private final GatewayProperties properties;
    private final Problems problems;
    private final Set<InetAddress> trustedProxies;

    public RateLimitFilter(@Qualifier("generalRateLimiter") RedisRateLimiter general,
            @Qualifier("credentialRateLimiter") RedisRateLimiter credentials,
            GatewayProperties properties, Problems problems) {
        this.general = general;
        this.credentials = credentials;
        this.properties = properties;
        this.problems = problems;
        // Literal addresses only: ofLiteral never consults DNS, and exact matches leave no range to get wrong.
        this.trustedProxies = Set.copyOf(properties.trustedProxies().stream().map(InetAddress::ofLiteral).toList());
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        boolean strict = CREDENTIAL_PATHS.contains(exchange.getRequest().getPath().value());
        RedisRateLimiter limiter = strict ? credentials : general;
        GatewayProperties.Limit limit = strict ? properties.credentials() : properties.general();

        String client = clientAddress(exchange.getRequest().getRemoteAddress(),
                exchange.getRequest().getHeaders().getFirst(REAL_IP), trustedProxies);
        return limiter.isAllowed(strict ? "credentials" : "general", client).flatMap(result -> {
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
     * The address of the direct connection, unless that is a trusted proxy: then the address the
     * proxy reports in X-Real-IP. X-Forwarded-For is ignored, because a client can set it freely
     * and a proxy only appends to it. A client's own X-Real-IP is ignored for the same reason.
     */
    static String clientAddress(InetSocketAddress remote, String realIp, Set<InetAddress> trustedProxies) {
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        InetAddress peer = remote.getAddress();
        if (trustedProxies.contains(peer) && realIp != null && ADDRESS.matcher(realIp.strip()).matches()) {
            return realIp.strip();
        }
        return peer.getHostAddress();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }
}
