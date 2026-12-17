package com.veyra.platform.messaging;

import com.veyra.platform.Ids;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Stores messages in the transaction of the change they announce. Either both are kept or
 * neither is. {@link OutboxPublisher} sends them afterwards.
 */
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;

    public Outbox(JdbcClient jdbc, JsonMapper json, ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator) {
        this.jdbc = jdbc;
        this.json = json;
        this.tracer = tracer;
        this.propagator = propagator;
    }

    /** @param partitionKey messages with the same key arrive in the order in which they were stored */
    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(String topic, Object partitionKey, UUID aggregateId, String type, int version,
            Object payload) {
        String cause = MDC.get(MessageDispatcher.CAUSATION_KEY);
        Envelope envelope = new Envelope(Ids.next(), type, version, aggregateId, Instant.now(),
                Correlation.current(), cause == null ? null : UUID.fromString(cause), json.valueToTree(payload));
        jdbc.sql("""
                insert into outbox_messages (event_id, topic, partition_key, envelope, traceparent)
                values (:eventId, :topic, :key, cast(:envelope as jsonb), :traceparent)
                """)
                .param("eventId", envelope.eventId())
                .param("topic", topic)
                .param("key", partitionKey.toString())
                .param("envelope", json.writeValueAsString(envelope))
                .param("traceparent", traceparent())
                .update();
    }

    /** The publisher runs later and in another thread, so the current trace must be stored. */
    private String traceparent() {
        Tracer currentTracer = tracer.getIfAvailable();
        Propagator currentPropagator = propagator.getIfAvailable();
        TraceContext context = currentTracer == null ? null : currentTracer.currentTraceContext().context();
        if (context == null || currentPropagator == null) {
            return null;
        }
        Map<String, String> headers = new HashMap<>();
        currentPropagator.inject(context, headers, (carrier, name, value) -> carrier.put(name, value));
        return headers.get("traceparent");
    }
}
