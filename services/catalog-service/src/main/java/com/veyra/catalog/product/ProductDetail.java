package com.veyra.catalog.product;

import com.veyra.catalog.category.CategoryResponse;
import java.util.List;
import java.util.UUID;

public record ProductDetail(UUID id, long version, String name, String description, ProductStatus status,
        CategoryResponse category, List<Variant> variants, List<ProductImage> images) {

    public record Variant(UUID id, String sku, String name, Money price) {
    }

    static ProductDetail from(Product product) {
        List<Variant> variants = product.getVariants().stream()
                .map(variant -> new Variant(variant.getId(), variant.getSku(), variant.getName(),
                        new Money(variant.getPriceMinor(), product.getCurrency())))
                .toList();
        return new ProductDetail(product.getId(), product.getVersion(), product.getName(), product.getDescription(),
                product.getStatus(), CategoryResponse.from(product.getCategory()), variants, product.getImages());
    }
}
