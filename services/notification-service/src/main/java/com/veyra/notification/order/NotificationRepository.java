package com.veyra.notification.order;

import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Repository
class NotificationRepository {

    enum Status { PENDING, SENT, FAILED }

    /** A message that must be sent now. */
    record Due(UUID id, NotificationType type, Map<String, String> details, String orderNumber, String email,
            int attempts, UUID correlationId) {
    }

    /** For administrators. Leaves out the address of the customer, which they find in the order. */
    record Summary(UUID id, UUID orderId, NotificationType type, Status status, int attempts, String lastError,
            Instant createdAt, Instant sentAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    NotificationRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void saveContact(UUID orderId, String orderNumber, String email) {
        jdbc.sql("""
                insert into order_contacts (order_id, order_number, email) values (:orderId, :orderNumber, :email)
                on conflict do nothing
                """)
                .param("orderId", orderId).param("orderNumber", orderNumber).param("email", email).update();
    }

    /** Does nothing if the order already has a message of this type, because services can repeat their events. */
    void add(UUID orderId, NotificationType type, Map<String, String> details) {
        jdbc.sql("""
                insert into notifications (id, order_id, type, details, correlation_id)
                values (:id, :orderId, :type, cast(:details as jsonb), :correlationId)
                on conflict (order_id, type) do nothing
                """)
                .param("id", Ids.next()).param("orderId", orderId).param("type", type.name())
                .param("details", json.writeValueAsString(details)).param("correlationId", Correlation.current())
                .update();
    }

    /**
     * Claims the next due message. Its next attempt is scheduled at once, so that a crash while
     * sending neither loses it nor blocks it. Messages whose contact is not known yet stay behind.
     */
    @Transactional
    public Optional<Due> claimNext(Duration retryInterval) {
        return jdbc.sql("""
                with next as (
                    select n.id, c.order_number, c.email
                    from notifications n join order_contacts c on c.order_id = n.order_id
                    where n.status = 'PENDING' and n.next_attempt_at <= now()
                    order by n.next_attempt_at, n.id limit 1 for update of n skip locked
                )
                update notifications n
                   set attempts = attempts + 1,
                       next_attempt_at = now() + make_interval(secs => :seconds * power(2, least(attempts, 7)))
                  from next where next.id = n.id
                returning n.*, next.order_number, next.email
                """)
                .param("seconds", retryInterval.toMillis() / 1000.0)
                .query((row, number) -> new Due(row.getObject("id", UUID.class),
                        NotificationType.valueOf(row.getString("type")),
                        json.readValue(row.getString("details"), new TypeReference<Map<String, String>>() { }),
                        row.getString("order_number"), row.getString("email"), row.getInt("attempts"),
                        row.getObject("correlation_id", UUID.class)))
                .optional();
    }

    void markSent(UUID id) {
        jdbc.sql("update notifications set status = 'SENT', sent_at = now(), last_error = null where id = :id")
                .param("id", id).update();
    }

    void markFailed(UUID id, String error, boolean giveUp) {
        jdbc.sql("update notifications set status = :status, last_error = :error where id = :id")
                .param("id", id).param("status", (giveUp ? Status.FAILED : Status.PENDING).name())
                .param("error", error).update();
    }

    /** @return false if there is no failed message with this ID */
    boolean retry(UUID id) {
        return jdbc.sql("""
                update notifications set status = 'PENDING', attempts = 0, next_attempt_at = now()
                where id = :id and status = 'FAILED'
                """).param("id", id).update() == 1;
    }

    @Transactional(readOnly = true)
    public PageResponse<Summary> list(Status status, UUID orderId, int page, int size) {
        List<String> conditions = new ArrayList<>(List.of("true"));
        Map<String, Object> parameters = new HashMap<>();
        if (status != null) {
            conditions.add("status = :status");
            parameters.put("status", status.name());
        }
        if (orderId != null) {
            conditions.add("order_id = :orderId");
            parameters.put("orderId", orderId);
        }
        String from = " from notifications where " + String.join(" and ", conditions);
        long total = jdbc.sql("select count(*)" + from).params(parameters).query(Long.class).single();
        parameters.put("limit", size);
        parameters.put("offset", (long) page * size);
        List<Summary> items = jdbc.sql("select *" + from + " order by created_at desc, id limit :limit offset :offset")
                .params(parameters).query(NotificationRepository::summary).list();
        return PageResponse.of(items, page, size, total);
    }

    /** Failed ones, and those that have waited for an hour because their order was never announced. */
    double countStuck() {
        return jdbc.sql("""
                select count(*) from notifications n
                where n.status = 'FAILED' or (n.status = 'PENDING' and n.created_at < now() - interval '1 hour'
                    and not exists (select 1 from order_contacts c where c.order_id = n.order_id))
                """).query(Double.class).single();
    }

    /** Email addresses are personal data and only needed while something can still happen to the order. */
    int deleteOldContacts() {
        return jdbc.sql("delete from order_contacts where created_at < now() - interval '180 days'").update();
    }

    private static Summary summary(ResultSet row, int number) throws SQLException {
        OffsetDateTime sentAt = row.getObject("sent_at", OffsetDateTime.class);
        return new Summary(row.getObject("id", UUID.class), row.getObject("order_id", UUID.class),
                NotificationType.valueOf(row.getString("type")), Status.valueOf(row.getString("status")),
                row.getInt("attempts"), row.getString("last_error"),
                row.getObject("created_at", OffsetDateTime.class).toInstant(),
                sentAt == null ? null : sentAt.toInstant());
    }
}
