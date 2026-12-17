package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.payment.payment.Payment.CancelReason;
import com.veyra.payment.payment.Payment.FailureReason;
import com.veyra.payment.payment.Payment.Status;
import com.veyra.payment.provider.PaymentProvider.ProviderPayment;
import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class PaymentRepository {

    private final JdbcClient jdbc;

    PaymentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return false if the order already has a payment. Waits for a simultaneous transaction that creates it. */
    boolean insertRequested(UUID orderId, UUID customerId, Money amount, Instant payBefore) {
        return jdbc.sql("""
                insert into payments (id, order_id, customer_id, amount_minor, currency, status, pay_before,
                                      correlation_id, next_action_at)
                values (:id, :orderId, :customerId, :amountMinor, :currency, 'REQUESTED', :payBefore,
                        :correlationId, now())
                on conflict (order_id) do nothing
                """)
                .param("id", Ids.next()).param("orderId", orderId).param("customerId", customerId)
                .param("amountMinor", amount.amountMinor()).param("currency", amount.currency())
                .param("payBefore", payBefore.atOffset(ZoneOffset.UTC))
                .param("correlationId", Correlation.current()).update() == 1;
    }

    /** Remembers that the order must never be paid. */
    boolean insertCancelled(UUID orderId, FailureReason reason) {
        return jdbc.sql("""
                insert into payments (id, order_id, status, failure_reason, correlation_id)
                values (:id, :orderId, 'FAILED', :reason, :correlationId)
                on conflict (order_id) do nothing
                """)
                .param("id", Ids.next()).param("orderId", orderId).param("reason", reason.name())
                .param("correlationId", Correlation.current()).update() == 1;
    }

    Optional<Payment> find(UUID id) {
        return jdbc.sql("select * from payments where id = :id").param("id", id)
                .query(PaymentRepository::payment).optional();
    }

    Optional<Payment> findForUpdate(UUID id) {
        return jdbc.sql("select * from payments where id = :id for update").param("id", id)
                .query(PaymentRepository::payment).optional();
    }

    Optional<Payment> findByOrderForUpdate(UUID orderId) {
        return jdbc.sql("select * from payments where order_id = :orderId for update").param("orderId", orderId)
                .query(PaymentRepository::payment).optional();
    }

    Optional<Payment> findOfCustomer(String column, UUID value, UUID customerId) {
        return jdbc.sql("select * from payments where customer_id = :customerId and "
                        + (column.equals("order_id") ? "order_id" : "id") + " = :value")
                .param("customerId", customerId).param("value", value)
                .query(PaymentRepository::payment).optional();
    }

    PageResponse<Payment> list(Status status, int page, int size) {
        String where = status == null ? "" : " where status = '" + status.name() + "'";
        long total = jdbc.sql("select count(*) from payments" + where).query(Long.class).single();
        List<Payment> items = jdbc.sql("select * from payments" + where
                        + " order by created_at desc, id limit :limit offset :offset")
                .param("limit", size).param("offset", (long) page * size)
                .query(PaymentRepository::payment).list();
        return PageResponse.of(items, page, size, total);
    }

    /**
     * Takes one payment that is due and schedules its next attempt at once, so that a crash or a
     * second instance neither loses nor repeats the work.
     */
    Optional<Payment> claimDue(Duration retryInterval) {
        return jdbc.sql("""
                update payments
                   set attempts = attempts + 1,
                       next_action_at = now() + make_interval(secs => :seconds * power(2, least(attempts, 5)))
                 where id = (select id from payments where next_action_at <= now()
                             order by next_action_at limit 1 for update skip locked)
                returning *
                """)
                .param("seconds", retryInterval.toMillis() / 1000.0)
                .query(PaymentRepository::payment).optional();
    }

    void open(UUID id, String provider, ProviderPayment created, Duration nextCheck) {
        jdbc.sql("""
                update payments
                   set status = 'OPEN', provider = :provider, provider_payment_id = :providerPaymentId,
                       client_secret = :clientSecret, checkout_url = :checkoutUrl, attempts = 0,
                       next_action_at = now() + make_interval(secs => :seconds), updated_at = now()
                 where id = :id
                """)
                .param("id", id).param("provider", provider).param("providerPaymentId", created.id())
                .param("clientSecret", created.clientSecret()).param("checkoutUrl", created.checkoutUrl())
                .param("seconds", nextCheck.toMillis() / 1000.0).update();
    }

    void checkLater(UUID id, Duration nextCheck) {
        jdbc.sql("""
                update payments set attempts = 0, next_action_at = now() + make_interval(secs => :seconds)
                where id = :id and status = 'OPEN' and cancel_reason is null
                """)
                .param("id", id).param("seconds", nextCheck.toMillis() / 1000.0).update();
    }

    void requestCancellation(UUID id, CancelReason reason) {
        jdbc.sql("""
                update payments set cancel_reason = :reason, attempts = 0, next_action_at = now(), updated_at = now()
                where id = :id
                """).param("id", id).param("reason", reason.name()).update();
    }

    void succeed(UUID id, Instant paidAt) {
        jdbc.sql("""
                update payments set status = 'SUCCEEDED', paid_at = :paidAt, client_secret = null,
                       next_action_at = null, attempts = 0, updated_at = now()
                where id = :id
                """).param("id", id).param("paidAt", paidAt.atOffset(ZoneOffset.UTC)).update();
    }

    void fail(UUID id, FailureReason reason) {
        jdbc.sql("""
                update payments set status = 'FAILED', failure_reason = :reason, client_secret = null,
                       next_action_at = null, attempts = 0, updated_at = now()
                where id = :id
                """).param("id", id).param("reason", reason.name()).update();
    }

    void recordTransaction(UUID paymentId, String type, boolean succeeded, String detail) {
        jdbc.sql("""
                insert into payment_transactions (id, payment_id, type, outcome, detail)
                values (:id, :paymentId, :type, :outcome, :detail)
                """)
                .param("id", Ids.next()).param("paymentId", paymentId).param("type", type)
                .param("outcome", succeeded ? "SUCCEEDED" : "FAILED").param("detail", detail).update();
    }

    private static Payment payment(ResultSet row, int number) throws SQLException {
        String currency = row.getString("currency");
        String cancelReason = row.getString("cancel_reason");
        String failureReason = row.getString("failure_reason");
        return new Payment(row.getObject("id", UUID.class), row.getObject("order_id", UUID.class),
                row.getObject("customer_id", UUID.class),
                currency == null ? null : new Money(row.getLong("amount_minor"), currency),
                Status.valueOf(row.getString("status")), row.getString("provider"),
                row.getString("provider_payment_id"), row.getString("client_secret"), row.getString("checkout_url"),
                instant(row, "pay_before"), cancelReason == null ? null : CancelReason.valueOf(cancelReason),
                failureReason == null ? null : FailureReason.valueOf(failureReason), instant(row, "paid_at"),
                row.getObject("correlation_id", UUID.class), row.getInt("attempts"), instant(row, "created_at"));
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
