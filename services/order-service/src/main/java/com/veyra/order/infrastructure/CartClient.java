package com.veyra.order.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.veyra.platform.http.InternalClient;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Reads the customer's cart with the customer's own token, so this service needs no extra rights. */
@Component
public class CartClient {

    /** @param id null if the cart is empty */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Cart(UUID id, List<Item> items) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Item(String sku, int quantity) {
    }

    private final InternalClient cart;

    CartClient(RestClient.Builder builder, @Value("${veyra.services.cart}") String baseUrl) {
        this.cart = new InternalClient(builder, baseUrl, "CART_UNAVAILABLE",
                "The cart is unavailable. Try again shortly.");
    }

    public Cart fetch(String accessToken) {
        return cart.get(http -> http.get().uri("/api/v1/cart")
                .headers(headers -> headers.setBearerAuth(accessToken))
                .retrieve().body(Cart.class));
    }
}
