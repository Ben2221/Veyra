package com.veyra.catalog.product;

import java.util.UUID;

public record ProductSummary(UUID id, String name, ProductStatus status, String categorySlug, Money fromPrice,
        String imageUrl, boolean inStock) {
}
