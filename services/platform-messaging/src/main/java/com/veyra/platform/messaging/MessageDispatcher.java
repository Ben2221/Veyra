package com.veyra.platform.messaging;

import com.veyra.platform.web.CorrelationIdFilter;
import jakarta.validation.Validator;
import java.util.Map;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Opens the envelope and calls the handler for the message type. */
public class MessageDispatcher {

    static final String CAUSATION_KEY = "causationId";

    private final JsonMapper json;
    private final Validator validator;

    public MessageDispatcher(JsonMapper json, Validator validator) {
        this.json = json.rebuild().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        this.validator = validator;
    }

    /**
     * While the handler runs, log lines and outgoing messages carry the IDs of this message.
     *
     * @return false if there is no handler for the type, which is normal for events and an error for commands
     */
    public boolean dispatch(ConsumerRecord<String, String> record, Map<String, Consumer<Message>> handlers) {
        Envelope envelope = read(record);
        Consumer<Message> handler = handlers.get(envelope.eventType());
        if (handler == null) {
            return false;
        }
        try (MDC.MDCCloseable _ = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, envelope.correlationId().toString());
                MDC.MDCCloseable _ = MDC.putCloseable(CAUSATION_KEY, envelope.eventId().toString())) {
            handler.accept(new Message(envelope, json, validator));
        }
        return true;
    }

    private Envelope read(ConsumerRecord<String, String> record) {
        if (record.value() == null) {
            throw new UnprocessableMessageException("The message is empty");
        }
        Envelope envelope;
        try {
            envelope = json.readValue(record.value(), Envelope.class);
        } catch (JacksonException e) {
            throw new UnprocessableMessageException("The message is not a valid envelope", e);
        }
        if (envelope == null || envelope.eventId() == null || envelope.eventType() == null
                || envelope.occurredAt() == null || envelope.correlationId() == null || envelope.payload() == null
                || !envelope.payload().isObject()) {
            throw new UnprocessableMessageException("The envelope is incomplete");
        }
        return envelope;
    }
}
