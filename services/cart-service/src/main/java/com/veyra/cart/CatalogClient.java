package com.veyra.cart;

import com.veyra.platform.http.InternalClient;
import java.util.Arrays;
import java.util.Collection;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Reads current prices from Catalog. */
@Component
class CatalogClient {

    private final InternalClient catalog;

    CatalogClient(RestClient.Builder builder, @Value("${veyra.services.catalog}") String baseUrl) {
        this.catalog = new InternalClient(builder, baseUrl, "CATALOG_UNAVAILABLE",
                "Current prices are unavailable. Try again shortly.");
    }

    /** @return offers by SKU; a SKU that is not for sale is missing */
    Map<String, VariantOffer> offers(Collection<String> skus) {
        if (skus.isEmpty()) {
            return Map.of();
        }
        VariantOffer[] offers = catalog.get(http -> http.get()
                .uri("/api/v1/variants", uri -> uri.queryParam("sku", skus.toArray()).build())
                .retrieve()
                .body(VariantOffer[].class));
        return Arrays.stream(offers).collect(Collectors.toMap(VariantOffer::sku, Function.identity()));
    }
}
