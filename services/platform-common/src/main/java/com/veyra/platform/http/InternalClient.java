package com.veyra.platform.http;

import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.CorrelationIdFilter;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.net.ConnectException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Reads from another Veyra service. After repeated failures the circuit breaker refuses calls
 * for a while, so that requests fail at once instead of each waiting for a timeout.
 *
 * <p>A service that uses this class needs the restclient starter and resilience4j-circuitbreaker.
 */
public final class InternalClient {

    private static final Logger log = LoggerFactory.getLogger(InternalClient.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;
    private final CircuitBreaker breaker;
    private final String failureCode;
    private final String failureDetail;

    /** @param failureCode reported to the client with {@code failureDetail} and status 503 */
    public InternalClient(RestClient.Builder builder, String baseUrl, String failureCode, String failureDetail) {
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
        this.breaker = CircuitBreaker.of(baseUrl, CircuitBreakerConfig.custom()
                .slidingWindowSize(20)
                .minimumNumberOfCalls(10)
                .failureRateThreshold(50)
                .waitDurationInOpenState(Duration.ofSeconds(10))
                .permittedNumberOfCallsInHalfOpenState(3)
                .build());
        this.failureCode = failureCode;
        this.failureDetail = failureDetail;
    }

    /** @param request must be safe to repeat */
    public <T> T get(Function<RestClient, T> request) {
        try {
            return breaker.executeSupplier(() -> retryingOnce(request));
        } catch (CallNotPermittedException | RestClientException e) {
            log.warn("{}: {}", failureCode, e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, failureCode, failureDetail);
        }
    }

    /** Retries only a refused connection. Retrying a timeout would add load to a slow service. */
    private <T> T retryingOnce(Function<RestClient, T> request) {
        try {
            return fetch(request);
        } catch (ResourceAccessException e) {
            if (e.getCause() instanceof ConnectException) {
                return fetch(request);
            }
            throw e;
        }
    }

    private <T> T fetch(Function<RestClient, T> request) {
        T body = request.apply(http);
        if (body == null) {
            throw new RestClientException("The response has no content");
        }
        return body;
    }
}
