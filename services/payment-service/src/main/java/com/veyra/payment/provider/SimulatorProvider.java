package com.veyra.payment.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.veyra.payment.Money;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/** Talks to services/payment-simulator the way a real adapter talks to its provider. */
class SimulatorProvider implements PaymentProvider {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(5);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record WebhookBody(String id, String type, UUID paymentReference, UUID refundReference, long amountMinor,
            String currency, Instant occurredAt) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record PaymentBody(String id, PaymentState status, String clientSecret, String checkoutUrl, Instant paidAt) {

        ProviderPayment toPayment() {
            return new ProviderPayment(id, status, clientSecret, checkoutUrl, paidAt);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record RefundBody(String id, RefundState status) {

        ProviderRefund toRefund() {
            return new ProviderRefund(id, status);
        }
    }

    private final RestClient http;
    private final JsonMapper json;
    private final String webhookSecret;

    SimulatorProvider(RestClient.Builder builder, JsonMapper json, String url, String apiKey, String webhookSecret) {
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1).connectTimeout(CONNECT_TIMEOUT).build());
        requests.setReadTimeout(READ_TIMEOUT);
        this.http = builder.baseUrl(url).requestFactory(requests)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey).build();
        this.json = json;
        this.webhookSecret = webhookSecret;
    }

    @Override
    public String name() {
        return "simulator";
    }

    @Override
    public ProviderPayment create(UUID paymentId, Money amount) {
        return call(() -> post(paymentId, Map.of("reference", paymentId, "amountMinor", amount.amountMinor(),
                "currency", amount.currency()), PaymentBody.class, "/v1/payments")).toPayment();
    }

    @Override
    public ProviderPayment fetch(String providerPaymentId) {
        return call(() -> http.get().uri("/v1/payments/{id}", providerPaymentId).retrieve().body(PaymentBody.class))
                .toPayment();
    }

    @Override
    public ProviderPayment cancel(String providerPaymentId) {
        return call(() -> http.post().uri("/v1/payments/{id}/cancel", providerPaymentId).retrieve()
                .body(PaymentBody.class)).toPayment();
    }

    @Override
    public ProviderRefund refund(UUID refundId, UUID key, String providerPaymentId, Money amount) {
        return call(() -> post(key, Map.of("reference", refundId, "amountMinor", amount.amountMinor()),
                RefundBody.class, "/v1/payments/{id}/refunds", providerPaymentId)).toRefund();
    }

    @Override
    public ProviderRefund fetchRefund(String providerRefundId) {
        return call(() -> http.get().uri("/v1/refunds/{id}", providerRefundId).retrieve().body(RefundBody.class))
                .toRefund();
    }

    @Override
    public String signatureHeader() {
        return "Simulator-Signature";
    }

    @Override
    public boolean isAuthentic(String body, String signature) {
        return WebhookSignature.isValid(body, signature, webhookSecret, Instant.now());
    }

    @Override
    public ProviderEvent parse(String body) {
        WebhookBody event = json.readValue(body, WebhookBody.class);
        EventType type = switch (event.type()) {
            case "payment.succeeded" -> EventType.PAYMENT_SUCCEEDED;
            case "payment.declined" -> EventType.PAYMENT_DECLINED;
            case "refund.succeeded" -> EventType.REFUND_SUCCEEDED;
            case "refund.failed" -> EventType.REFUND_FAILED;
            default -> EventType.OTHER;
        };
        return new ProviderEvent(event.id(), type, event.paymentReference(), event.refundReference(),
                new Money(event.amountMinor(), event.currency()), event.occurredAt());
    }

    private <T> T post(UUID idempotencyKey, Object body, Class<T> type, String path, Object... variables) {
        return http.post().uri(path, variables).header("Idempotency-Key", idempotencyKey.toString())
                .contentType(MediaType.APPLICATION_JSON).body(body).retrieve().body(type);
    }

    private static <T> T call(Supplier<T> request) {
        try {
            T answer = request.get();
            if (answer == null) {
                throw new ProviderUnavailableException("The provider sent an empty answer", null);
            }
            return answer;
        } catch (HttpClientErrorException.TooManyRequests | HttpClientErrorException.RequestTimeout
                | HttpClientErrorException.Unauthorized e) {
            // A wrong API key is our mistake and must not end anybody's payment.
            throw new ProviderUnavailableException(e.getMessage(), e);
        } catch (HttpClientErrorException e) {
            throw new ProviderRejectedException(e.getMessage(), e);
        } catch (RestClientException e) {
            throw new ProviderUnavailableException(e.getMessage(), e);
        }
    }
}
