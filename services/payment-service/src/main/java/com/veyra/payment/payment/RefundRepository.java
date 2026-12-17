package com.veyra.payment.payment;

import com.veyra.payment.payment.Refund.Status;
import com.veyra.platform.Ids;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Every change happens while the payment's row is locked. */
@Repository
class RefundRepository {

    private final JdbcClient jdbc;

    RefundRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Refund> find(UUID id) {
        return jdbc.sql("select * from refunds where id = :id").param("id", id)
                .query(RefundRepository::refund).optional();
    }

    /** Failed refunds do not count, because their money was not returned. */
    long totalOf(UUID paymentId) {
        return jdbc.sql("""
                select coalesce(sum(amount_minor), 0) from refunds where payment_id = :id and status <> 'FAILED'
                """).param("id", paymentId).query(Long.class).single();
    }

    void insert(UUID id, UUID paymentId, long amountMinor, String reason) {
        jdbc.sql("""
                insert into refunds (id, provider_key, payment_id, amount_minor, reason, status, next_action_at)
                values (:id, :id, :paymentId, :amountMinor, :reason, 'REQUESTED', now())
                """)
                .param("id", id).param("paymentId", paymentId).param("amountMinor", amountMinor)
                .param("reason", reason).update();
    }

    /** See {@link PaymentRepository#claimDue}. */
    Optional<Refund> claimDue(Duration retryInterval) {
        return jdbc.sql("""
                update refunds
                   set attempts = attempts + 1,
                       next_action_at = now() + make_interval(secs => :seconds * power(2, least(attempts, 5)))
                 where id = (select id from refunds where next_action_at <= now()
                             order by next_action_at limit 1 for update skip locked)
                returning *
                """)
                .param("seconds", retryInterval.toMillis() / 1000.0)
                .query(RefundRepository::refund).optional();
    }

    /**
     * If the provider knows the failed refund, it needs a new key to make another one. Without an
     * answer from the provider the key must stay, because the refund may exist after all.
     */
    void retry(UUID id) {
        jdbc.sql("""
                update refunds set status = 'REQUESTED', failure_reason = null, provider_refund_id = null,
                       provider_key = case when provider_refund_id is null then provider_key else :newKey end,
                       attempts = 0, next_action_at = now(), updated_at = now()
                where id = :id
                """).param("id", id).param("newKey", Ids.next()).update();
    }

    void initiate(UUID id, String providerRefundId, Duration nextCheck) {
        jdbc.sql("""
                update refunds set status = 'INITIATED', provider_refund_id = :providerRefundId, attempts = 0,
                       next_action_at = now() + make_interval(secs => :seconds), updated_at = now()
                where id = :id
                """)
                .param("id", id).param("providerRefundId", providerRefundId)
                .param("seconds", nextCheck.toMillis() / 1000.0).update();
    }

    /** @param manualReference null unless an operator made the refund outside Veyra */
    void complete(UUID id, String manualReference) {
        jdbc.sql("""
                update refunds set status = 'COMPLETED', failure_reason = null, manual_reference = :reference,
                       next_action_at = null, attempts = 0, updated_at = now()
                where id = :id
                """).param("id", id).param("reference", manualReference).update();
    }

    void fail(UUID id, String reason) {
        jdbc.sql("""
                update refunds set status = 'FAILED', failure_reason = :reason, next_action_at = null,
                       updated_at = now()
                where id = :id
                """).param("id", id).param("reason", reason).update();
    }

    private static Refund refund(ResultSet row, int number) throws SQLException {
        return new Refund(row.getObject("id", UUID.class), row.getObject("payment_id", UUID.class),
                row.getLong("amount_minor"), Status.valueOf(row.getString("status")),
                row.getObject("provider_key", UUID.class), row.getString("provider_refund_id"), row.getString("failure_reason"), row.getInt("attempts"));
    }
}
