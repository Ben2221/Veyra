package com.veyra.order.infrastructure;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.veyra.order.domain.Money;
import com.veyra.platform.http.InternalClient;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Reads authoritative prices. */
@Component
public class CatalogClient {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Offer(String sku, String productName, String variantName, Money price) {
    }

    private final InternalClient catalog;

    CatalogClient(RestClient.Builder builder, @Value("${veyra.services.catalog}") String baseUrl) {
        this.catalog = new InternalClient(builder, baseUrl, "CATALOG_UNAVAILABLE",
                "Current prices are unavailable. Try again shortly.");
    }

    /** @return offers by SKU; a SKU that is not for sale is missing */
    public Map<String, Offer> offers(List<String> skus) {
        Offer[] offers = catalog.get(http -> http.get()
                .uri("/api/v1/variants", uri -> uri.queryParam("sku", skus.toArray()).build())
                .retrieve().body(Offer[].class));
        return Arrays.stream(offers).collect(Collectors.toMap(Offer::sku, Function.identity()));
    }
}
