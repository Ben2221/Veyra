package com.veyra.gateway;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/** Gives every request a correlation ID, passes it on, returns it, and writes one access log line. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationFilter implements WebFilter {

    static final String HEADER = "X-Correlation-Id";
    static final String ATTRIBUTE = CorrelationFilter.class.getName() + ".id";

    private static final Logger log = LoggerFactory.getLogger("com.veyra.gateway.access");

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        long startedAt = System.nanoTime();
        String correlationId = validOrNew(exchange.getRequest().getHeaders().getFirst(HEADER));
        exchange.getAttributes().put(ATTRIBUTE, correlationId);

        ServerWebExchange traced = exchange.mutate()
                .request(request -> request.headers(headers -> headers.set(HEADER, correlationId)))
                .build();
        // Set at commit time, because the proxied response brings its own copy of the header.
        traced.getResponse().beforeCommit(() -> {
            traced.getResponse().getHeaders().set(HEADER, correlationId);
            return Mono.empty();
        });

        return chain.filter(traced).doFinally(signal -> {
            var status = traced.getResponse().getStatusCode();
            // The path only: query strings can contain personal data.
            log.atInfo()
                    .addKeyValue("correlationId", correlationId)
                    .addKeyValue("method", traced.getRequest().getMethod().name())
                    .addKeyValue("path", traced.getRequest().getPath().value())
                    .addKeyValue("status", status == null ? 0 : status.value())
                    .addKeyValue("durationMs", (System.nanoTime() - startedAt) / 1_000_000)
                    .log("request completed");
        });
    }

    private static String validOrNew(String candidate) {
        if (candidate != null && candidate.length() == 36) {
            try {
                return UUID.fromString(candidate).toString();
            } catch (IllegalArgumentException e) {
                // Not a UUID: replaced below.
            }
        }
        return UUID.randomUUID().toString();
    }
}
