package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class PaymentController {

    /** Names no amount: the Order Service has already requested the payment with the correct total. */
    record PayRequest(@NotNull UUID orderId) {
    }

    /**
     * What the browser needs to pay at the provider.
     *
     * @param clientSecret null, like {@code checkoutUrl}, if the payment can no longer be paid
     */
    record CustomerPayment(UUID id, UUID orderId, Payment.Status status, Money amount, String provider,
            String clientSecret, String checkoutUrl, Instant payBefore) {

        static CustomerPayment from(Payment payment) {
            boolean open = payment.status() == Payment.Status.OPEN;
            return new CustomerPayment(payment.id(), payment.orderId(), payment.status(), payment.amount(),
                    payment.provider(), open ? payment.clientSecret() : null, open ? payment.checkoutUrl() : null,
                    payment.payBefore());
        }
    }

    record AdminPayment(UUID id, UUID orderId, UUID customerId, Payment.Status status, Money amount, String provider,
            String providerPaymentId, Payment.FailureReason failureReason, Instant paidAt, Instant createdAt) {

        static AdminPayment from(Payment payment) {
            return new AdminPayment(payment.id(), payment.orderId(), payment.customerId(), payment.status(),
                    payment.amount(), payment.provider(), payment.providerPaymentId(), payment.failureReason(),
                    payment.paidAt(), payment.createdAt());
        }
    }

    record ManualRefund(@NotBlank @Size(max = 200) String reference) {
    }

    private final PaymentRepository payments;
    private final PaymentService service;

    PaymentController(PaymentRepository payments, PaymentService service) {
        this.payments = payments;
        this.service = service;
    }

    /** Creates nothing, so repeating it is safe. */
    @PostMapping("/payments")
    CustomerPayment pay(@AuthenticationPrincipal Jwt token, @Valid @RequestBody PayRequest request) {
        return payments.findOfCustomer("order_id", request.orderId(), userId(token))
                .filter(payment -> payment.status() != Payment.Status.REQUESTED)
                .map(CustomerPayment::from)
                // The same answer for an order of somebody else, so that its existence stays hidden.
                .orElseThrow(() -> ApiException.conflict("PAYMENT_NOT_READY",
                        "The payment is not ready yet. Try again shortly."));
    }

    @GetMapping("/payments/{id}")
    CustomerPayment get(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return payments.findOfCustomer("id", id, userId(token)).map(CustomerPayment::from)
                .orElseThrow(() -> ApiException.notFound("The payment"));
    }

    @GetMapping("/admin/payments")
    PageResponse<AdminPayment> list(@RequestParam(required = false) Payment.Status status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        PageResponse<Payment> found = payments.list(status, page, size);
        List<AdminPayment> items = found.items().stream().map(AdminPayment::from).toList();
        return PageResponse.of(items, page, size, found.totalItems());
    }

    @PostMapping("/admin/payments/{id}/refunds/{refundId}/record")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recordManualRefund(@AuthenticationPrincipal Jwt token, @PathVariable UUID id, @PathVariable UUID refundId,
            @Valid @RequestBody ManualRefund request) {
        service.recordManualRefund(userId(token), id, refundId, request.reference());
    }

    private static UUID userId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
