package com.veyra.catalog.product;

import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The public catalogue. Shows only active products. */
@RestController
@RequestMapping("/api/v1/products")
class ProductController {

    private final ProductQueries queries;
    private final ProductService products;
    private final ProductCache cache;

    ProductController(ProductQueries queries, ProductService products, ProductCache cache) {
        this.queries = queries;
        this.products = products;
        this.cache = cache;
    }

    @GetMapping
    PageResponse<ProductSummary> list(
            @RequestParam(required = false) String category,
            @RequestParam(required = false) @Min(0) Long minPrice,
            @RequestParam(required = false) @Min(0) Long maxPrice,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new ProductQueries.Filter(null, category, minPrice, maxPrice, ProductStatus.ACTIVE),
                sort, page, size);
    }

    @GetMapping("/search")
    PageResponse<ProductSummary> search(
            @RequestParam @NotBlank @Size(max = 200) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) @Min(0) Long minPrice,
            @RequestParam(required = false) @Min(0) Long maxPrice,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new ProductQueries.Filter(q, category, minPrice, maxPrice, ProductStatus.ACTIVE),
                sort, page, size);
    }

    @GetMapping("/{id}")
    ProductDetail get(@PathVariable UUID id) {
        return cache.get(id).orElseGet(() -> {
            ProductDetail product = products.get(id);
            if (product.status() != ProductStatus.ACTIVE) {
                throw ApiException.notFound("The product");
            }
            cache.put(product);
            return product;
        });
    }
}
