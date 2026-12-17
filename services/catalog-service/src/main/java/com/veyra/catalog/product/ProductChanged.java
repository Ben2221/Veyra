package com.veyra.catalog.product;

import java.util.UUID;

/** Something that a product page shows has changed. Published inside this service only; see ProductEvents for Kafka. */
public record ProductChanged(UUID productId) {
}
