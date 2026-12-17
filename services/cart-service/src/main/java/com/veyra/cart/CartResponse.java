package com.veyra.cart;

import java.util.List;
import java.util.UUID;

/**
 * @param id       null while the cart is empty
 * @param subtotal at current prices, without unavailable items; null while the cart is empty
 */
record CartResponse(UUID id, List<Item> items, Money subtotal) {

    /**
     * @param id             the SKU, because a cart holds each SKU once
     * @param unitPrice      the current price; null, like the names, if the item is no longer sold
     * @param priceWhenAdded the price the customer last accepted
     * @param available      whether the item is still sold
     * @param stock          IN_STOCK, LOW_STOCK or OUT_OF_STOCK as Catalog reports it, or null if the item is no
     *                       longer sold. Not a promise: stock is reserved when the order is placed.
     */
    record Item(String id, String sku, UUID productId, String productName, String variantName, String imageUrl,
            int quantity, boolean available, String stock, Money unitPrice, Money priceWhenAdded, boolean priceChanged,
            Money lineTotal) {
    }
}
