package com.veyra.catalog.product;

import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Shows products in every status and never reads the cache. */
@RestController
@RequestMapping("/api/v1/admin/products")
class AdminProductController {

    private final ProductQueries queries;
    private final ProductService products;

    AdminProductController(ProductQueries queries, ProductService products) {
        this.queries = queries;
        this.products = products;
    }

    @GetMapping
    PageResponse<ProductSummary> list(
            @RequestParam(required = false) @Size(min = 1, max = 200) String q,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) ProductStatus status,
            @RequestParam(required = false) String sort,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new ProductQueries.Filter(q, category, null, null, status), sort, page, size);
    }

    @GetMapping("/{id}")
    ProductDetail get(@PathVariable UUID id) {
        return products.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ProductDetail create(@AuthenticationPrincipal Jwt token, @Valid @RequestBody ProductRequest request) {
        return products.create(actorId(token), request);
    }

    @PutMapping("/{id}")
    ProductDetail update(@AuthenticationPrincipal Jwt token, @PathVariable UUID id,
            @Valid @RequestBody ProductRequest request) {
        return products.update(actorId(token), id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void archive(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        products.archive(actorId(token), id);
    }

    private static UUID actorId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
