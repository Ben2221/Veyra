package com.veyra.platform.messaging;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** A received message. The payload is read on request, because only the handler knows its type. */
public final class Message {

    private final Envelope envelope;
    private final JsonMapper json;
    private final Validator validator;

    Message(Envelope envelope, JsonMapper json, Validator validator) {
        this.envelope = envelope;
        this.json = json;
        this.validator = validator;
    }

    public UUID eventId() {
        return envelope.eventId();
    }

    /** When the producer says it happened. Messages of different topics arrive in any order. */
    public Instant occurredAt() {
        return envelope.occurredAt();
    }

    /**
     * Unknown fields are ignored, so that a producer can add one without breaking its consumers.
     *
     * @throws UnprocessableMessageException if the version is different or a constraint of the type is violated
     */
    public <T> T payload(int version, Class<T> type) {
        if (envelope.eventVersion() != version) {
            throw new UnprocessableMessageException(
                    envelope.eventType() + " has the unsupported version " + envelope.eventVersion());
        }
        T payload;
        try {
            payload = json.treeToValue(envelope.payload(), type);
        } catch (JacksonException e) {
            throw new UnprocessableMessageException(envelope.eventType() + " has an invalid payload", e);
        }
        Set<ConstraintViolation<T>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            // Names the fields only: the values may be personal data.
            throw new UnprocessableMessageException(envelope.eventType() + " has invalid fields: "
                    + violations.stream().map(violation -> violation.getPropertyPath().toString()).sorted().toList());
        }
        return payload;
    }
}
