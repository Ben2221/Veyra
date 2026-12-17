package com.veyra.platform.audit;

import com.veyra.platform.Ids;
import com.veyra.platform.web.CorrelationIdFilter;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Appends to the service's own audit_log table, in the transaction of the audited change. */
public class AuditLog {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AuditLog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID actorId, String action, UUID targetId, Map<String, ?> details) {
        jdbc.sql("""
                insert into audit_log (id, actor_id, action, target_id, details, correlation_id)
                values (:id, :actorId, :action, :targetId, cast(:details as jsonb), :correlationId)
                """)
                .param("id", Ids.next())
                .param("actorId", actorId)
                .param("action", action)
                .param("targetId", targetId)
                .param("details", json.writeValueAsString(details))
                .param("correlationId", MDC.get(CorrelationIdFilter.MDC_KEY))
                .update();
    }
}
