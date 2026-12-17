package com.veyra.cart;

import com.veyra.platform.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
class CartService {

    private static final CartResponse EMPTY = new CartResponse(null, List.of(), null);

    private final CartStore carts;
    private final CatalogClient catalog;

    CartService(CartStore carts, CatalogClient catalog) {
        this.carts = carts;
        this.catalog = catalog;
    }

    CartResponse get(UUID customerId) {
        return carts.find(customerId).map(this::atCurrentPrices).orElse(EMPTY);
    }

    CartResponse add(UUID customerId, String sku, int quantity) {
        VariantOffer offer = catalog.offers(List.of(sku)).get(sku);
        if (offer == null) {
            throw ApiException.notFound("The product");
        }
        requireDone(carts.add(customerId, sku, quantity, offer.price()));
        return get(customerId);
    }

    /** Also accepts the current price, so a price change is no longer reported afterwards. */
    CartResponse setQuantity(UUID customerId, String sku, int quantity) {
        if (carts.find(customerId).filter(cart -> cart.contains(sku)).isEmpty()) {
            throw ApiException.notFound("The cart item");
        }
        VariantOffer offer = catalog.offers(List.of(sku)).get(sku);
        if (offer == null) {
            throw ApiException.conflict("PRODUCT_UNAVAILABLE", "The product is no longer sold. Remove it instead.");
        }
        requireDone(carts.setQuantity(customerId, sku, quantity, offer.price()));
        return get(customerId);
    }

    /** Does not need Catalog, so an item can always be removed. Repeating the call changes nothing. */
    void remove(UUID customerId, String sku) {
        carts.remove(customerId, sku);
    }

    private CartResponse atCurrentPrices(StoredCart cart) {
        Map<String, VariantOffer> offers = catalog.offers(
                cart.items().stream().map(StoredCart.Item::sku).toList());
        List<CartResponse.Item> items = cart.items().stream()
                .map(item -> describe(item, cart.currency(), offers.get(item.sku())))
                .toList();
        long subtotal = items.stream().filter(CartResponse.Item::available)
                .mapToLong(item -> item.lineTotal().amountMinor()).sum();
        return new CartResponse(cart.id(), items, new Money(subtotal, cart.currency()));
    }

    private static CartResponse.Item describe(StoredCart.Item item, String currency, VariantOffer offer) {
        Money priceWhenAdded = new Money(item.priceMinor(), currency);
        if (offer == null) {
            return new CartResponse.Item(item.sku(), item.sku(), null, null, null, null, item.quantity(), false,
                    null, null, priceWhenAdded, false, null);
        }
        Money price = offer.price();
        return new CartResponse.Item(item.sku(), item.sku(), offer.productId(), offer.productName(),
                offer.variantName(), offer.imageUrl(), item.quantity(), true, offer.stock(), price, priceWhenAdded,
                !price.equals(priceWhenAdded), new Money(price.amountMinor() * item.quantity(), price.currency()));
    }

    private static void requireDone(CartStore.Outcome outcome) {
        switch (outcome) {
            case DONE -> { }
            case NOT_IN_CART -> throw ApiException.notFound("The cart item");
            case CART_FULL -> throw ApiException.conflict("CART_FULL",
                    "A cart holds at most " + CartStore.MAX_ITEMS + " different items.");
            case QUANTITY_LIMIT -> throw ApiException.conflict("QUANTITY_LIMIT",
                    "A cart holds at most " + CartStore.MAX_QUANTITY + " units of one item.");
            case CURRENCY_MISMATCH -> throw ApiException.conflict("CURRENCY_MISMATCH",
                    "The cart contains items in another currency.");
        }
    }
}
