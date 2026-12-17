package com.veyra.cart;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/** Answers price lookups like Catalog: only SKUs that are for sale appear in the result. */
class StubCatalog {

    final Map<String, Money> prices = new ConcurrentHashMap<>();
    final AtomicInteger requests = new AtomicInteger();
    volatile int status = 200;

    private final HttpServer server;

    StubCatalog() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/api/v1/variants", exchange -> {
            requests.incrementAndGet();
            String query = URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8);
            // "futureField" proves that a new field in Catalog does not break the cart.
            byte[] body = Arrays.stream(query.split("&"))
                    .map(parameter -> parameter.substring("sku=".length()))
                    .filter(prices::containsKey)
                    .map(sku -> """
                            {"sku": "%s", "variantName": "Black", "productId": "0197a1c0-0000-7000-8000-00000000a001",
                             "productName": "Mug", "price": {"amountMinor": %d, "currency": "%s"}, "imageUrl": null,
                             "stock": "LOW_STOCK", "futureField": true}
                            """.formatted(sku, prices.get(sku).amountMinor(), prices.get(sku).currency()))
                    .collect(Collectors.joining(",", "[", "]"))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            try (var out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    String url() {
        return "http://localhost:" + server.getAddress().getPort();
    }
}
