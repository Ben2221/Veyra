package com.veyra.order.api;

import com.veyra.order.application.OrderSagaService;
import com.veyra.order.application.OrderViews;
import com.veyra.order.domain.OrderStatus;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class AdminOrderController {

    private final OrderViews views;
    private final OrderQueries queries;
    private final OrderSagaService saga;

    AdminOrderController(OrderViews views, OrderQueries queries, OrderSagaService saga) {
        this.views = views;
        this.queries = queries;
        this.saga = saga;
    }

    @GetMapping("/admin/orders")
    PageResponse<OrderQueries.Summary> list(
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) Boolean needsAttention,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new OrderQueries.Filter(customerId, status, needsAttention), page, size);
    }

    @GetMapping("/admin/orders/{id}")
    OrderViews.AdminDetail get(@PathVariable UUID id) {
        return views.forAdministrator(id);
    }

    @PostMapping("/admin/orders/{id}/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderViews.AdminDetail retry(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        saga.retryStep(UUID.fromString(token.getSubject()), id);
        return views.forAdministrator(id);
    }

    /**
     * The path belongs to payments, but whether an order may be refunded is decided here. See
     * docs/adr/0012-admin-refund-through-the-order-service.md.
     */
    @PostMapping("/payments/{paymentId}/refund")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderViews.AdminDetail refund(@AuthenticationPrincipal Jwt token, @PathVariable UUID paymentId) {
        return views.forAdministrator(saga.refundDelivered(UUID.fromString(token.getSubject()), paymentId));
    }
}
