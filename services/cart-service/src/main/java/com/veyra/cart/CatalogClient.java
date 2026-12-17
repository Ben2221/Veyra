package com.veyra.cart;

import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.CorrelationIdFilter;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Reads current prices from Catalog. After repeated failures the circuit breaker refuses calls
 * for a while, so that requests fail at once instead of each waiting for a timeout.
 */
@Component
class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final CircuitBreaker breaker = CircuitBreaker.of("catalog", CircuitBreakerConfig.custom()
            .slidingWindowSize(20)
            .minimumNumberOfCalls(10)
            .failureRateThreshold(50)
            .waitDurationInOpenState(Duration.ofSeconds(10))
            .permittedNumberOfCallsInHalfOpenState(3)
            .build());

    CatalogClient(RestClient.Builder builder, @Value("${veyra.services.catalog}") String baseUrl) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TIMEOUT)
                .build());
        requests.setReadTimeout(TIMEOUT);
        this.http = builder
                .baseUrl(baseUrl)
                .requestFactory(requests)
                .requestInterceptor((request, body, execution) -> {
                    String correlationId = MDC.get(CorrelationIdFilter.MDC_KEY);
                    if (correlationId != null) {
                        request.getHeaders().set(CorrelationIdFilter.HEADER, correlationId);
                    }
                    return execution.execute(request, body);
                })
                .build();
    }

    /** @return offers by SKU; a SKU that is not for sale is missing */
    Map<String, VariantOffer> offers(Collection<String> skus) {
        if (skus.isEmpty()) {
            return Map.of();
        }
        try {
            return breaker.executeSupplier(() -> fetchRetryingOnce(skus));
        } catch (CallNotPermittedException | RestClientException e) {
            log.warn("Catalog is unavailable: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CATALOG_UNAVAILABLE",
                    "Current prices are unavailable. Try again shortly.");
        }
    }

    /** Retries only a refused connection. Retrying a timeout would add load to a slow service. */
    private Map<String, VariantOffer> fetchRetryingOnce(Collection<String> skus) {
        try {
            return fetch(skus);
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof ConnectException) {
                return fetch(skus);
            }
            throw e;
        }
    }

    private Map<String, VariantOffer> fetch(Collection<String> skus) {
        VariantOffer[] offers = http.get()
                .uri("/api/v1/variants", uri -> uri.queryParam("sku", skus.toArray()).build())
                .retrieve()
                .body(VariantOffer[].class);
        if (offers == null) {
            throw new RestClientException("Catalog returned no content");
        }
        return Arrays.stream(offers).collect(Collectors.toMap(VariantOffer::sku, Function.identity()));
    }
}
