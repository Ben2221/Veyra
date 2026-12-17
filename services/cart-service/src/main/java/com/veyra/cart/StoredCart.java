package com.veyra.cart;

import java.util.List;
import java.util.UUID;

/** @param items in the order in which they were added */
record StoredCart(UUID id, String currency, List<Item> items) {

    /** @param priceMinor the price the customer saw when adding or last changing the item */
    record Item(String sku, int quantity, long priceMinor, long addedAt) {
    }

    boolean contains(String sku) {
        return items.stream().anyMatch(item -> item.sku().equals(sku));
    }
}
