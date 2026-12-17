package com.veyra.platform.messaging;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** See contracts/messages/envelope.v1.schema.json. */
record Envelope(UUID eventId, String eventType, int eventVersion, UUID aggregateId, Instant occurredAt,
        UUID correlationId, UUID causationId, JsonNode payload) {
}
