package com.veyra.order.application;

import com.veyra.order.domain.Order;
import com.veyra.order.infrastructure.CartClient;
import com.veyra.order.infrastructure.CatalogClient;
import com.veyra.order.infrastructure.IdempotencyKeys;
import com.veyra.platform.web.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a cart into an order. Reads from the other services before any transaction begins, so
 * that a slow one cannot hold a database connection.
 */
@Service
public class CheckoutService {

    private final CartClient carts;
    private final CatalogClient catalog;
    private final IdempotencyKeys keys;
    private final OrderCreation creation;
    private final JsonMapper json;

    CheckoutService(CartClient carts, CatalogClient catalog, IdempotencyKeys keys, OrderCreation creation,
            JsonMapper json) {
        this.carts = carts;
        this.catalog = catalog;
        this.keys = keys;
        this.creation = creation;
        this.json = json;
    }

    /** @return the ID of the order that belongs to the key, whether new or placed by an earlier request */
    public UUID checkOut(UUID customerId, String accessToken, UUID key, CheckoutRequest request) {
        String hash = hash(request);
        // Before reading the cart: the original order may have emptied it.
        Optional<IdempotencyKeys.Claim> earlier = keys.find(customerId, key);
        if (earlier.isPresent()) {
            return earlier.get().orderFor(hash);
        }

        CartClient.Cart cart = carts.fetch(accessToken);
        if (cart.items().isEmpty()) {
            throw ApiException.conflict("CART_EMPTY", "The cart is empty.");
        }
        List<Order.Item> items = atCurrentPrices(cart, request.expectedTotal().currency());
        if (Order.total(items) != request.expectedTotal().amountMinor()) {
            throw priceChanged();
        }
        return creation.create(customerId, key, hash, cart.id(), items, request);
    }

    private List<Order.Item> atCurrentPrices(CartClient.Cart cart, String currency) {
        Map<String, CatalogClient.Offer> offers =
                catalog.offers(cart.items().stream().map(CartClient.Item::sku).toList());
        List<String> unavailable = cart.items().stream().map(CartClient.Item::sku)
                .filter(sku -> !offers.containsKey(sku)).toList();
        if (!unavailable.isEmpty()) {
            throw ApiException.conflict("PRODUCT_UNAVAILABLE", "No longer sold: " + String.join(", ", unavailable));
        }
        return cart.items().stream().map(item -> {
            CatalogClient.Offer offer = offers.get(item.sku());
            if (!offer.price().currency().equals(currency)) {
                throw priceChanged();
            }
            return new Order.Item(item.sku(), offer.productName(), offer.variantName(), offer.price().amountMinor(),
                    item.quantity());
        }).toList();
    }

    private static ApiException priceChanged() {
        return ApiException.conflict("PRICE_CHANGED", "The total changed since the cart was displayed.");
    }

    private String hash(CheckoutRequest request) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(json.writeValueAsString(request).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
