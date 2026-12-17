package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.payment.provider.PaymentProvider;
import com.veyra.payment.provider.PaymentProvider.ProviderPayment;
import com.veyra.payment.provider.PaymentProvider.ProviderRefund;
import com.veyra.payment.provider.ProviderRejectedException;
import com.veyra.payment.provider.ProviderUnavailableException;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Makes every call to the provider: first a transaction that claims the work, then the call
 * without a transaction, then a transaction that records the answer. After a crash in between, the
 * work is simply due again, and the provider recognises the repeated call by its ID.
 *
 * <p>It also asks about open payments and refunds from time to time, in case a webhook was lost.
 */
@Component
class ProviderWorker {

    /** With growing pauses, about 40 minutes. Then an operator must find out what happened. */
    static final int MAX_REFUND_ATTEMPTS = 10;
    private static final Logger log = LoggerFactory.getLogger(ProviderWorker.class);

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentService service;
    private final PaymentProvider provider;
    private final JdbcClient jdbc;
    private final Duration retryInterval;

    ProviderWorker(PaymentRepository payments, RefundRepository refunds, PaymentService service,
            PaymentProvider provider, JdbcClient jdbc, MeterRegistry meters,
            @Value("${veyra.payment.retry-interval}") Duration retryInterval) {
        this.payments = payments;
        this.refunds = refunds;
        this.service = service;
        this.provider = provider;
        this.jdbc = jdbc;
        this.retryInterval = retryInterval;
        Gauge.builder("veyra.provider.stuck", this, ProviderWorker::countStuck)
                .description("Payments and refunds for which the provider has not answered several times")
                .register(meters);
    }

    @Scheduled(fixedDelayString = "${veyra.payment.worker-interval}")
    void work() {
        boolean more = true;
        while (more) {
            Optional<Payment> payment = payments.claimDue(retryInterval);
            Optional<Refund> refund = refunds.claimDue(retryInterval);
            more = payment.isPresent() || refund.isPresent();
            payment.ifPresent(this::advance);
            refund.ifPresent(this::advance);
        }
    }

    private void advance(Payment payment) {
        try {
            if (payment.status() == Payment.Status.REQUESTED) {
                service.opened(payment.id(), provider.create(payment.id(), payment.amount()));
                return;
            }
            ProviderPayment current = payment.cancelReason() == null
                    ? provider.fetch(payment.providerPaymentId())
                    : provider.cancel(payment.providerPaymentId());
            switch (current.state()) {
                case OPEN -> service.stillOpen(payment.id());
                case SUCCEEDED -> service.succeeded(payment.id(), payment.amount(), current.paidAt());
                case CANCELLED -> service.cancelled(payment.id());
            }
        } catch (ProviderUnavailableException e) {
            log.warn("No answer about payment {}, attempt {}: {}", payment.id(), payment.attempts(), e.getMessage());
        } catch (ProviderRejectedException e) {
            log.error("The provider rejected a call about payment {}: {}", payment.id(), e.getMessage());
            service.rejected(payment.id());
        } catch (RuntimeException e) {
            log.error("Payment {} could not be advanced", payment.id(), e);
        }
    }

    private void advance(Refund refund) {
        try {
            if (refund.status() == Refund.Status.REQUESTED) {
                Payment payment = payments.find(refund.paymentId()).orElseThrow();
                ProviderRefund accepted = provider.refund(refund.id(), refund.providerKey(),
                        payment.providerPaymentId(), new Money(refund.amountMinor(), payment.amount().currency()));
                service.refundInitiated(refund, accepted.id());
                settle(refund, accepted);
            } else {
                settle(refund, provider.fetchRefund(refund.providerRefundId()));
            }
        } catch (ProviderUnavailableException e) {
            log.warn("No answer about refund {}, attempt {}: {}", refund.id(), refund.attempts(), e.getMessage());
            if (refund.status() == Refund.Status.REQUESTED && refund.attempts() >= MAX_REFUND_ATTEMPTS) {
                service.refundFailed(refund.paymentId(), refund.id(), "retries_exhausted");
            }
        } catch (ProviderRejectedException e) {
            log.error("The provider rejected refund {}: {}", refund.id(), e.getMessage());
            service.refundFailed(refund.paymentId(), refund.id(), "provider_rejected");
        } catch (RuntimeException e) {
            log.error("Refund {} could not be advanced", refund.id(), e);
        }
    }

    private void settle(Refund refund, ProviderRefund current) {
        switch (current.state()) {
            case PENDING -> { }
            case SUCCEEDED -> service.refundCompleted(refund.paymentId(), refund.id());
            case FAILED -> service.refundFailed(refund.paymentId(), refund.id(), "provider_rejected");
        }
    }

    private double countStuck() {
        return jdbc.sql("""
                select (select count(*) from payments where next_action_at is not null and attempts >= 5)
                     + (select count(*) from refunds where status = 'REQUESTED' and attempts >= 5)
                """).query(Double.class).single();
    }
}
