package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.payment.payment.Payment.CancelReason;
import com.veyra.payment.payment.Payment.FailureReason;
import com.veyra.payment.payment.Payment.Status;
import com.veyra.payment.provider.PaymentProvider;
import com.veyra.payment.provider.PaymentProvider.ProviderPayment;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.messaging.UnprocessableMessageException;
import com.veyra.platform.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Records decisions about payments and announces them. Each method is one transaction that first
 * locks the payment, so webhooks, commands and the worker act one after another. Nothing here
 * contacts the provider; {@link ProviderWorker} does that between transactions.
 */
@Service
public class PaymentService {

    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final PaymentEvents events;
    private final PaymentProvider provider;
    private final AuditLog audit;
    private final Duration reconcileInterval;

    PaymentService(PaymentRepository payments, RefundRepository refunds, PaymentEvents events,
            PaymentProvider provider, AuditLog audit,
            @Value("${veyra.payment.reconcile-interval}") Duration reconcileInterval) {
        this.payments = payments;
        this.refunds = refunds;
        this.events = events;
        this.provider = provider;
        this.audit = audit;
        this.reconcileInterval = reconcileInterval;
    }

    // --- Commands of the Order Service

    @Transactional
    public void initiate(UUID orderId, UUID customerId, Money amount, Instant payBefore) {
        if (!payments.insertRequested(orderId, customerId, amount, payBefore)) {
            events.announce(payments.findByOrderForUpdate(orderId).orElseThrow());
        }
    }

    /** An open payment is closed only once the provider confirms it: the customer may be paying right now. */
    @Transactional
    public void cancel(UUID orderId, CancelReason reason) {
        if (payments.insertCancelled(orderId, reason.failure)) {
            events.announce(payments.findByOrderForUpdate(orderId).orElseThrow());
            return;
        }
        Payment payment = payments.findByOrderForUpdate(orderId).orElseThrow();
        switch (payment.status()) {
            // The customer never received the secret, so nobody can pay, whatever the provider knows.
            case REQUESTED -> fail(payment, reason.failure);
            case OPEN -> {
                if (payment.cancelReason() == null) {
                    payments.requestCancellation(payment.id(), reason);
                }
            }
            case SUCCEEDED, FAILED -> events.announce(payment);
        }
    }

    @Transactional
    public void refund(UUID orderId, UUID refundId, Money amount, String reason) {
        Payment payment = payments.findByOrderForUpdate(orderId)
                .filter(found -> found.status() == Status.SUCCEEDED)
                .orElseThrow(() -> new UnprocessableMessageException("Order " + orderId + " was not paid"));
        Optional<Refund> existing = refunds.find(refundId);
        if (existing.isPresent() && existing.get().status() != Refund.Status.FAILED) {
            events.announce(payment, existing.get());
            return;
        }
        if (!amount.currency().equals(payment.amount().currency())
                || refunds.totalOf(payment.id()) + amount.amountMinor() > payment.amount().amountMinor()) {
            throw new UnprocessableMessageException("The refund exceeds the payment of order " + orderId);
        }
        // The Order Service repeats a failed refund only when an operator asks for it.
        if (existing.isPresent()) {
            refunds.retry(refundId);
        } else {
            refunds.insert(refundId, payment.id(), amount.amountMinor(), reason);
        }
    }

    // --- Answers of the provider

    @Transactional
    void opened(UUID id, ProviderPayment created) {
        Payment payment = load(id);
        // Cancelled while the provider was creating it. Nobody has the secret, so it stays unpaid.
        if (payment.status() != Status.REQUESTED) {
            return;
        }
        inFlowOf(payment, () -> {
            payments.open(id, provider.name(), created, reconcileInterval);
            payments.recordTransaction(id, "CREATE", true, created.id());
            events.announce(load(id));
        });
    }

    @Transactional
    void stillOpen(UUID id) {
        payments.checkLater(id, reconcileInterval);
    }

    @Transactional
    public void succeeded(UUID id, Money amount, Instant paidAt) {
        Payment payment = load(id);
        if (payment.status() == Status.SUCCEEDED) {
            return;
        }
        // Both contradict what the provider said before. Guessing could lose money, so an operator must look.
        if (payment.status() != Status.OPEN) {
            throw new IllegalStateException("Payment " + id + " succeeded although it is " + payment.status());
        }
        if (!payment.amount().equals(amount)) {
            throw new IllegalStateException("Payment " + id + " succeeded with a different amount");
        }
        inFlowOf(payment, () -> {
            payments.succeed(id, paidAt);
            payments.recordTransaction(id, "CAPTURE", true, null);
            events.announce(load(id));
        });
    }

    /** Not the end: the customer can try again until the payment is closed. */
    @Transactional
    public void declined(UUID id) {
        payments.recordTransaction(load(id).id(), "ATTEMPT", false, "declined");
    }

    @Transactional
    void cancelled(UUID id) {
        Payment payment = load(id);
        if (!payment.isFinal()) {
            inFlowOf(payment, () -> fail(payment,
                    payment.cancelReason() == null ? FailureReason.CANCELLED : payment.cancelReason().failure));
        }
    }

    @Transactional
    void rejected(UUID id) {
        Payment payment = load(id);
        if (payment.status() == Status.REQUESTED) {
            inFlowOf(payment, () -> fail(payment, FailureReason.PROVIDER_REJECTED));
        }
    }

    @Transactional
    void refundInitiated(Refund refund, String providerRefundId) {
        changeRefund(refund.paymentId(), refund.id(), current -> {
            if (current.status() != Refund.Status.REQUESTED) {
                return false;
            }
            refunds.initiate(refund.id(), providerRefundId, reconcileInterval);
            return true;
        });
    }

    @Transactional
    public void refundCompleted(UUID paymentId, UUID refundId) {
        changeRefund(paymentId, refundId, current -> {
            // Also after a failure: the provider's word counts, and an operator may have retried.
            if (current.status() == Refund.Status.COMPLETED) {
                return false;
            }
            refunds.complete(refundId, null);
            payments.recordTransaction(paymentId, "REFUND", true, refundId.toString());
            return true;
        });
    }

    @Transactional
    public void refundFailed(UUID paymentId, UUID refundId, String reason) {
        changeRefund(paymentId, refundId, current -> {
            if (current.status() == Refund.Status.COMPLETED || current.status() == Refund.Status.FAILED) {
                return false;
            }
            refunds.fail(refundId, reason);
            payments.recordTransaction(paymentId, "REFUND", false, refundId + ": " + reason);
            return true;
        });
    }

    // --- Operators

    /** For a refund that failed here and was then made by hand at the provider. */
    @Transactional
    public void recordManualRefund(UUID actorId, UUID paymentId, UUID refundId, String reference) {
        Payment payment = payments.findForUpdate(paymentId).orElseThrow(() -> ApiException.notFound("The payment"));
        Refund refund = refunds.find(refundId).filter(found -> found.paymentId().equals(paymentId))
                .orElseThrow(() -> ApiException.notFound("The refund"));
        if (refund.status() != Refund.Status.FAILED) {
            throw ApiException.conflict("INVALID_REFUND_STATE",
                    "Only a failed refund can be recorded by hand. This one is " + refund.status() + ".");
        }
        inFlowOf(payment, () -> {
            refunds.complete(refundId, reference);
            payments.recordTransaction(paymentId, "REFUND", true, "manual: " + reference);
            audit.record(actorId, "REFUND_RECORDED", paymentId, Map.of("refundId", refundId, "reference", reference));
            events.announce(payment, refunds.find(refundId).orElseThrow());
        });
    }

    // --- Shared

    private void fail(Payment payment, FailureReason reason) {
        payments.fail(payment.id(), reason);
        payments.recordTransaction(payment.id(), "CANCEL", true, reason.name());
        events.announce(load(payment.id()));
    }

    private void changeRefund(UUID paymentId, UUID refundId, java.util.function.Predicate<Refund> change) {
        Payment payment = load(paymentId);
        Refund refund = refunds.find(refundId).filter(found -> found.paymentId().equals(paymentId))
                .orElseThrow(() -> new IllegalStateException("There is no refund " + refundId));
        inFlowOf(payment, () -> {
            if (change.test(refund)) {
                events.announce(payment, refunds.find(refundId).orElseThrow());
            }
        });
    }

    /** A webhook or job belongs to the business flow in which the payment was requested. */
    private static void inFlowOf(Payment payment, Runnable action) {
        Correlation.with(payment.correlationId(), action);
    }

    private Payment load(UUID id) {
        return payments.findForUpdate(id)
                .orElseThrow(() -> new IllegalStateException("There is no payment " + id));
    }
}
