package com.veyra.catalog.product;

import com.veyra.catalog.category.CategoryResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ProductDetail(UUID id, long version, String name, String description, ProductStatus status,
        CategoryResponse category, List<Variant> variants, List<ProductImage> images) {

    public record Variant(UUID id, String sku, String name, Money price, StockStatus stock) {
    }

    /** @param stock the status of every variant, by SKU */
    static ProductDetail from(Product product, Map<String, StockStatus> stock) {
        List<Variant> variants = product.getVariants().stream()
                .map(variant -> new Variant(variant.getId(), variant.getSku(), variant.getName(),
                        new Money(variant.getPriceMinor(), product.getCurrency()), stock.get(variant.getSku())))
                .toList();
        return new ProductDetail(product.getId(), product.getVersion(), product.getName(), product.getDescription(),
                product.getStatus(), CategoryResponse.from(product.getCategory()), variants, product.getImages());
    }
}
