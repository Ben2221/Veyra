package com.veyra.catalog.product;

import java.util.UUID;

/** A variant that can be bought now, at its current price. */
record VariantOffer(String sku, String variantName, UUID productId, String productName, Money price,
        String imageUrl, StockStatus stock) {
}
