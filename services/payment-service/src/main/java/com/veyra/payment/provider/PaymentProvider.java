package com.veyra.payment.provider;

import com.veyra.payment.Money;
import java.time.Instant;
import java.util.UUID;

/**
 * An external payment provider. It is the authority on whether a payment succeeded.
 *
 * <p>Methods that contact it throw {@link ProviderUnavailableException} if the outcome is
 * unknown, and {@link ProviderRejectedException} if it refused. They are never called inside a
 * database transaction. Repeating a call with the same ID has no further effect.
 */
public interface PaymentProvider {

    enum PaymentState { OPEN, SUCCEEDED, CANCELLED }

    enum RefundState { PENDING, SUCCEEDED, FAILED }

    /** @param paidAt null unless it succeeded */
    record ProviderPayment(String id, PaymentState state, String clientSecret, String checkoutUrl, Instant paidAt) {
    }

    record ProviderRefund(String id, RefundState state) {
    }

    enum EventType { PAYMENT_SUCCEEDED, PAYMENT_DECLINED, REFUND_SUCCEEDED, REFUND_FAILED, OTHER }

    /**
     * The content of a webhook.
     *
     * @param paymentId Veyra's ID, which the provider received when the payment was created
     * @param refundId  Veyra's ID, or null if the event is not about a refund
     */
    record ProviderEvent(String id, EventType type, UUID paymentId, UUID refundId, Money amount, Instant occurredAt) {
    }

    String name();

    ProviderPayment create(UUID paymentId, Money amount);

    ProviderPayment fetch(String providerPaymentId);

    /** @return the final state, which is SUCCEEDED if the customer was faster */
    ProviderPayment cancel(String providerPaymentId);

    /** @param key identifies the request, so that repeating it returns the money once */
    ProviderRefund refund(UUID refundId, UUID key, String providerPaymentId, Money amount);

    ProviderRefund fetchRefund(String providerRefundId);

    String signatureHeader();

    /** @param body exactly as received, because any reformatting would change the signature */
    boolean isAuthentic(String body, String signature);

    ProviderEvent parse(String body);
}
