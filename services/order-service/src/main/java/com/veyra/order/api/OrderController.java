package com.veyra.order.api;

import com.veyra.order.application.CheckoutRequest;
import com.veyra.order.application.CheckoutService;
import com.veyra.order.application.OrderSagaService;
import com.veyra.order.application.OrderViews;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** A customer's own orders. */
@RestController
@RequestMapping("/api/v1/orders")
class OrderController {

    private final CheckoutService checkout;
    private final OrderSagaService saga;
    private final OrderViews views;
    private final OrderQueries queries;

    OrderController(CheckoutService checkout, OrderSagaService saga, OrderViews views, OrderQueries queries) {
        this.checkout = checkout;
        this.saga = saga;
        this.views = views;
        this.queries = queries;
    }

    /** Accepts the order before stock is checked. The client follows its status. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    OrderViews.Detail place(@AuthenticationPrincipal Jwt token, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody CheckoutRequest request) {
        UUID orderId = checkout.checkOut(customerId(token), token.getTokenValue(), key, request);
        return views.forCustomer(customerId(token), orderId);
    }

    @GetMapping
    PageResponse<OrderQueries.Summary> list(@AuthenticationPrincipal Jwt token,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new OrderQueries.Filter(customerId(token), null, null), page, size);
    }

    @GetMapping("/{id}")
    OrderViews.Detail get(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return views.forCustomer(customerId(token), id);
    }

    /**
     * Only requests the cancellation: the order is cancelled once it can no longer be paid and its
     * stock is released. If it was already paid, the money is refunded.
     */
    @PostMapping("/{id}/cancel")
    @ResponseStatus(HttpStatus.ACCEPTED)
    OrderViews.Detail cancel(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        saga.cancel(customerId(token), id);
        return views.forCustomer(customerId(token), id);
    }

    private static UUID customerId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
