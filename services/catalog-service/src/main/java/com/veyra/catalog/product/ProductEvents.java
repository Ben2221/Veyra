package com.veyra.catalog.product;

import com.veyra.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Tells other services about products. Contracts: contracts/messages/catalog. */
@Component
class ProductEvents {

    private static final String TOPIC = "veyra.catalog.events";

    record Variant(UUID variantId, String sku, Money price) {
    }

    /** The full state, so that a consumer needs no earlier event to understand it. */
    record Payload(UUID productId, String name, UUID categoryId, ProductStatus status, long version,
            List<Variant> variants) {
    }

    private final Outbox outbox;

    ProductEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    void created(Product product) {
        publish("ProductCreated", product);
    }

    void updated(Product product) {
        publish("ProductUpdated", product);
    }

    /** The product must have been flushed, or the event would carry its previous version. */
    private void publish(String type, Product product) {
        List<Variant> variants = product.getVariants().stream()
                .map(variant -> new Variant(variant.getId(), variant.getSku(),
                        new Money(variant.getPriceMinor(), product.getCurrency())))
                .toList();
        outbox.publish(TOPIC, product.getId(), product.getId(), type, 1, new Payload(product.getId(),
                product.getName(), product.getCategory().getId(), product.getStatus(), product.getVersion(), variants));
    }
}
