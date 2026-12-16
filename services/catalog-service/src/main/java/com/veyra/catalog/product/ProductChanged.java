package com.veyra.catalog.product;

import java.util.UUID;

/** Published inside this service only. The Kafka events of the catalogue arrive with the outbox in Phase 4. */
public record ProductChanged(UUID productId) {
}
