package com.veyra.order;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Stands in for Cart and Catalog. Carts belong to access tokens, prices to SKUs. */
class StubShop {

    static final UUID CART_ID = UUID.randomUUID();

    final Map<String, Map<String, Integer>> carts = new ConcurrentHashMap<>();
    final Map<String, Long> prices = new ConcurrentHashMap<>();
    volatile int cartStatus = 200;
    volatile int catalogStatus = 200;

    private final HttpServer server;

    StubShop() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/api/v1/cart", exchange -> {
            String token = exchange.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
            Map<String, Integer> items = carts.getOrDefault(token, Map.of());
            respond(exchange, cartStatus, """
                    {"id": %s, "items": [%s], "subtotal": null}
                    """.formatted(items.isEmpty() ? "null" : "\"" + CART_ID + "\"",
                    items.entrySet().stream().map(item -> """
                            {"id": "%1$s", "sku": "%1$s", "quantity": %2$d, "available": true}
                            """.formatted(item.getKey(), item.getValue())).collect(Collectors.joining(","))));
        });
        server.createContext("/api/v1/variants", exchange -> respond(exchange, catalogStatus,
                prices.entrySet().stream()
                        .filter(price -> exchange.getRequestURI().getQuery().contains("sku=" + price.getKey()))
                        .map(price -> """
                                {"sku": "%s", "variantName": "Black", "productName": "Mug", "imageUrl": null,
                                 "price": {"amountMinor": %d, "currency": "USD"}}
                                """.formatted(price.getKey(), price.getValue()))
                        .collect(Collectors.joining(",", "[", "]"))));
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }

    private static void respond(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (var out = exchange.getResponseBody()) {
            out.write(body);
        }
    }
}
