package com.veyra.cart;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.util.UUID;

/**
 * What Catalog currently sells under a SKU. Unknown fields are ignored, so that Catalog can add
 * one without breaking this service.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record VariantOffer(String sku, String variantName, UUID productId, String productName, Money price,
        String imageUrl, String stock) {
}
