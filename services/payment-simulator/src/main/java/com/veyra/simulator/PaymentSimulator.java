package com.veyra.simulator;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A payment provider in miniature: it creates, cancels and refunds payments for a server that
 * knows the API key, lets a customer who knows the client secret pay, and reports results in
 * signed webhooks. It decides whether a payment succeeded or was cancelled, whichever came first.
 *
 * <p>Payments are kept in memory, so a restart forgets them. No card data is involved.
 */
public final class PaymentSimulator implements AutoCloseable {

    public static final String SIGNATURE_HEADER = "Simulator-Signature";
    private static final int WEBHOOK_ATTEMPTS = 6;

    private static final class Payment {
        final String id = "pay_" + UUID.randomUUID();
        final String clientSecret = "secret_" + UUID.randomUUID();
        String reference;
        long amountMinor;
        String currency;
        String status = "OPEN";
        Instant paidAt;
        Scenario scenario;
        long refundedMinor;
        boolean rejectedRefund;
    }

    private static final class Refund {
        final String id = "ref_" + UUID.randomUUID();
        String reference;
        Payment payment;
        long amountMinor;
        String status = "PENDING";
    }

    private record Answer(int status, Object body) {
    }

    private final HttpServer server;
    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build();
    private final ScheduledExecutorService background = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "simulator-webhooks");
        thread.setDaemon(true);
        return thread;
    });
    private final JsonMapper json = JsonMapper.builder().build();
    private final String publicUrl;
    private final String apiKey;
    private final String webhookSecret;
    // Guarded by this. One lock makes every decision about a payment atomic.
    private final Map<String, Payment> payments = new HashMap<>();
    private final Map<String, Refund> refunds = new HashMap<>();
    private final Map<String, Payment> paymentsByKey = new HashMap<>();
    private final Map<String, Refund> refundsByKey = new HashMap<>();
    private volatile String webhookUrl;
    private volatile boolean available = true;

    /**
     * @param port      0 for any free port
     * @param publicUrl the address under which the customer reaches this server, or null for localhost
     */
    public PaymentSimulator(int port, String publicUrl, String apiKey, String webhookSecret) {
        this.apiKey = apiKey;
        this.webhookSecret = webhookSecret;
        try {
            this.server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.publicUrl = publicUrl == null ? url() : publicUrl;
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    public void sendWebhooksTo(String url) {
        this.webhookUrl = url;
    }

    /** While unavailable, every call from the server is answered with 503. Customers can still pay. */
    public void setAvailable(boolean available) {
        this.available = available;
    }

    @Override
    public void close() {
        server.stop(0);
        background.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        Answer answer;
        try {
            byte[] body = exchange.getRequestBody().readAllBytes();
            answer = route(exchange, body.length == 0 ? json.createObjectNode() : json.readTree(body));
        } catch (JacksonException | IllegalArgumentException e) {
            answer = error(400, "invalid_request");
        }
        byte[] response = json.writeValueAsBytes(answer.body());
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        // The customer's browser calls the checkout address from the storefront's origin.
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type");
        exchange.sendResponseHeaders(answer.status(), response.length);
        try (var out = exchange.getResponseBody()) {
            out.write(response);
        }
    }

    private Answer route(HttpExchange exchange, JsonNode body) {
        String method = exchange.getRequestMethod();
        String[] path = exchange.getRequestURI().getPath().substring(1).split("/");
        if (method.equals("OPTIONS") || path[0].equals("health")) {
            return new Answer(200, Map.of("status", "UP"));
        }
        if (path[0].equals("checkout") && path.length == 2 && method.equals("POST")) {
            return pay(path[1], body);
        }
        if (!path[0].equals("v1")) {
            return error(404, "not_found");
        }
        String authorization = exchange.getRequestHeaders().getFirst("Authorization");
        if (authorization == null || !MessageDigest.isEqual(bytes(authorization), bytes("Bearer " + apiKey))) {
            return error(401, "invalid_api_key");
        }
        if (!available) {
            return error(503, "unavailable");
        }
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        String call = method + " " + (path.length > 1 ? path[1] : "") + (path.length > 3 ? " " + path[3] : "");
        if (path.length == 2 && call.equals("POST payments")) {
            return create(key, body);
        }
        if (path.length == 3 && call.equals("GET payments")) {
            return fetchPayment(path[2]);
        }
        if (path.length == 4 && call.equals("POST payments cancel")) {
            return cancel(path[2]);
        }
        if (path.length == 4 && call.equals("POST payments refunds")) {
            return refund(key, path[2], body);
        }
        if (path.length == 3 && call.equals("GET refunds")) {
            return fetchRefund(path[2]);
        }
        return error(404, "not_found");
    }

    private synchronized Answer create(String key, JsonNode body) {
        if (key == null) {
            return error(400, "idempotency_key_required");
        }
        Payment payment = paymentsByKey.get(key);
        if (payment == null) {
            payment = new Payment();
            payment.reference = body.path("reference").asString("");
            payment.amountMinor = body.path("amountMinor").asLong(0);
            payment.currency = body.path("currency").asString("");
            payments.put(payment.id, payment);
            paymentsByKey.put(key, payment);
        }
        return describe(payment);
    }

    private synchronized Answer fetchPayment(String id) {
        Payment payment = payments.get(id);
        return payment == null ? error(404, "not_found") : describe(payment);
    }

    /** Answers with the final state. A payment that has succeeded stays that way. */
    private synchronized Answer cancel(String id) {
        Payment payment = payments.get(id);
        if (payment == null) {
            return error(404, "not_found");
        }
        if (payment.status.equals("OPEN")) {
            payment.status = "CANCELLED";
        }
        return describe(payment);
    }

    private synchronized Answer pay(String id, JsonNode body) {
        Payment payment = payments.get(id);
        if (payment == null || !MessageDigest.isEqual(bytes(payment.clientSecret),
                bytes(body.path("clientSecret").asString("")))) {
            return error(404, "not_found");
        }
        Scenario scenario = Scenario.valueOf(body.path("scenario").asString("APPROVE"));
        if (!payment.status.equals("OPEN")) {
            return error(409, "payment_is_" + payment.status.toLowerCase(Locale.ROOT));
        }
        if (scenario == Scenario.DECLINE) {
            send("payment.declined", payment, null, 1);
            return error(402, "declined");
        }
        payment.status = "SUCCEEDED";
        payment.paidAt = Instant.now();
        payment.scenario = scenario;
        switch (scenario) {
            case APPROVE_WITHOUT_WEBHOOK -> { }
            case APPROVE_WITH_REPEATED_WEBHOOK -> send("payment.succeeded", payment, null, 10);
            default -> send("payment.succeeded", payment, null, 1);
        }
        return new Answer(200, Map.of("id", payment.id, "status", payment.status));
    }

    private synchronized Answer refund(String key, String id, JsonNode body) {
        Payment payment = payments.get(id);
        if (payment == null) {
            return error(404, "not_found");
        }
        if (key == null) {
            return error(400, "idempotency_key_required");
        }
        Refund refund = refundsByKey.get(key);
        if (refund == null) {
            long amount = body.path("amountMinor").asLong(0);
            if (!payment.status.equals("SUCCEEDED") || payment.refundedMinor + amount > payment.amountMinor) {
                return error(422, "not_refundable");
            }
            refund = new Refund();
            refund.payment = payment;
            refund.reference = body.path("reference").asString("");
            refund.amountMinor = amount;
            refunds.put(refund.id, refund);
            refundsByKey.put(key, refund);
            Refund created = refund;
            background.schedule(() -> settle(created), 200, TimeUnit.MILLISECONDS);
        }
        return describe(refund);
    }

    private synchronized void settle(Refund refund) {
        boolean rejected = refund.payment.scenario == Scenario.APPROVE_BUT_REJECT_FIRST_REFUND
                && !refund.payment.rejectedRefund;
        refund.status = rejected ? "FAILED" : "SUCCEEDED";
        if (rejected) {
            refund.payment.rejectedRefund = true;
        } else {
            refund.payment.refundedMinor += refund.amountMinor;
        }
        send(rejected ? "refund.failed" : "refund.succeeded", refund.payment, refund, 1);
    }

    private synchronized Answer fetchRefund(String id) {
        Refund refund = refunds.get(id);
        return refund == null ? error(404, "not_found") : describe(refund);
    }

    private Answer describe(Payment payment) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", payment.id);
        body.put("status", payment.status);
        body.put("clientSecret", payment.clientSecret);
        body.put("checkoutUrl", publicUrl + "/checkout/" + payment.id);
        body.put("amountMinor", payment.amountMinor);
        body.put("currency", payment.currency);
        body.put("paidAt", payment.paidAt == null ? null : payment.paidAt.toString());
        return new Answer(200, body);
    }

    private static Answer describe(Refund refund) {
        return new Answer(200, Map.of("id", refund.id, "status", refund.status));
    }

    private static Answer error(int status, String code) {
        return new Answer(status, Map.of("error", code));
    }

    private void send(String type, Payment payment, Refund refund, int copies) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("id", "evt_" + UUID.randomUUID());
        event.put("type", type);
        event.put("occurredAt", Instant.now().toString());
        event.put("paymentReference", payment.reference);
        event.put("refundReference", refund == null ? null : refund.reference);
        event.put("amountMinor", refund == null ? payment.amountMinor : refund.amountMinor);
        event.put("currency", payment.currency);
        String body = json.writeValueAsString(event);
        for (int i = 0; i < copies; i++) {
            background.execute(() -> deliver(body, 1));
        }
    }

    /** Tries again after 1, 2, 4, 8 and 16 seconds, as long as the receiver does not answer 2xx. */
    private void deliver(String body, int attempt) {
        boolean delivered;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(webhookUrl))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .header(SIGNATURE_HEADER, sign(body, Instant.now(), webhookSecret))
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            delivered = http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() / 100 == 2;
        } catch (IOException e) {
            delivered = false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!delivered && attempt < WEBHOOK_ATTEMPTS) {
            background.schedule(() -> deliver(body, attempt + 1), 1L << (attempt - 1), TimeUnit.SECONDS);
        }
    }

    /** {@code t=<seconds>,v1=<HMAC-SHA256 of "seconds.body" in hex>} */
    public static String sign(String body, Instant time, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(bytes(secret), "HmacSHA256"));
            long seconds = time.getEpochSecond();
            return "t=" + seconds + ",v1=" + HexFormat.of().formatHex(mac.doFinal(bytes(seconds + "." + body)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
