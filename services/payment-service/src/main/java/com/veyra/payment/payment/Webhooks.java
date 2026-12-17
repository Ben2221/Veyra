package com.veyra.payment.payment;

import com.veyra.payment.provider.PaymentProvider;
import com.veyra.payment.provider.PaymentProvider.ProviderEvent;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Stores verified webhooks at once and processes them afterwards. The provider therefore gets a
 * quick answer, and a failure here is retried without its help.
 */
@Component
class Webhooks {

    private static final int MAX_ATTEMPTS = 10;
    private static final Logger log = LoggerFactory.getLogger(Webhooks.class);

    private record Stored(String eventId, String payload) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final PaymentProvider provider;
    private final PaymentService payments;

    Webhooks(JdbcClient jdbc, PlatformTransactionManager transactions, PaymentProvider provider,
            PaymentService payments, MeterRegistry meters) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.provider = provider;
        this.payments = payments;
        Gauge.builder("veyra.webhooks.failed", this, Webhooks::countFailed)
                .description("Webhooks that could not be processed and need an operator").register(meters);
    }

    /** The primary key makes a repeated webhook harmless. */
    void store(String body) {
        ProviderEvent event = provider.parse(body);
        jdbc.sql("""
                insert into webhook_events (provider, provider_event_id, payload)
                values (:provider, :eventId, cast(:payload as jsonb))
                on conflict do nothing
                """)
                .param("provider", provider.name()).param("eventId", event.id()).param("payload", body).update();
    }

    @Scheduled(fixedDelayString = "${veyra.payment.worker-interval}")
    void processAll() {
        while (processNext()) {
            // One transaction per webhook.
        }
    }

    private boolean processNext() {
        String[] current = new String[1];
        try {
            return Boolean.TRUE.equals(transaction.execute(status -> {
                Optional<Stored> next = lockNext();
                next.ifPresent(stored -> {
                    current[0] = stored.eventId();
                    apply(provider.parse(stored.payload()));
                    jdbc.sql("""
                            update webhook_events set processed_at = now()
                            where provider = :provider and provider_event_id = :id
                            """).param("provider", provider.name()).param("id", stored.eventId()).update();
                });
                return next.isPresent();
            }));
        } catch (RuntimeException e) {
            if (current[0] == null) {
                throw e;
            }
            log.error("Webhook {} could not be processed", current[0], e);
            jdbc.sql("""
                    update webhook_events
                       set attempts = attempts + 1, retry_at = now() + interval '1 second' * power(2, attempts),
                           failed_at = case when attempts + 1 >= :max then now() end
                     where provider = :provider and provider_event_id = :id
                    """)
                    .param("max", MAX_ATTEMPTS).param("provider", provider.name()).param("id", current[0]).update();
            return true;
        }
    }

    private Optional<Stored> lockNext() {
        return jdbc.sql("""
                select provider_event_id, payload::text as payload from webhook_events
                where provider = :provider and processed_at is null and failed_at is null and retry_at <= now()
                order by received_at limit 1 for update skip locked
                """)
                .param("provider", provider.name())
                .query((row, number) -> new Stored(row.getString("provider_event_id"), row.getString("payload")))
                .optional();
    }

    private void apply(ProviderEvent event) {
        switch (event.type()) {
            case PAYMENT_SUCCEEDED -> payments.succeeded(event.paymentId(), event.amount(), event.occurredAt());
            case PAYMENT_DECLINED -> payments.declined(event.paymentId());
            case REFUND_SUCCEEDED -> payments.refundCompleted(event.paymentId(), event.refundId());
            case REFUND_FAILED -> payments.refundFailed(event.paymentId(), event.refundId(), "provider_rejected");
            case OTHER -> { }
        }
    }

    private double countFailed() {
        return jdbc.sql("select count(*) from webhook_events where failed_at is not null and processed_at is null")
                .query(Double.class).single();
    }

    @Scheduled(cron = "0 45 3 * * *")
    void deleteOld() {
        jdbc.sql("delete from webhook_events where processed_at < now() - interval '90 days'").update();
    }
}
