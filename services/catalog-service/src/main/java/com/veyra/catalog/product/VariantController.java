package com.veyra.catalog.product;

import jakarta.validation.constraints.Size;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authoritative prices for other services. Reads the database, never the cache. The gateway
 * does not route to it.
 */
@RestController
class VariantController {

    private final ProductQueries queries;

    VariantController(ProductQueries queries) {
        this.queries = queries;
    }

    /** A SKU that is unknown or not for sale is missing from the result. */
    @GetMapping("/api/v1/variants")
    List<VariantOffer> offers(@RequestParam @Size(min = 1, max = 100) List<String> sku) {
        return queries.findOffers(sku);
    }
}
