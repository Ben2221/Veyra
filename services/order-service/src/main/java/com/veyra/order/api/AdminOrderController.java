package com.veyra.order.api;

import com.veyra.order.application.OrderViews;
import com.veyra.order.domain.OrderStatus;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/admin/orders")
class AdminOrderController {

    private final OrderViews views;
    private final OrderQueries queries;

    AdminOrderController(OrderViews views, OrderQueries queries) {
        this.views = views;
        this.queries = queries;
    }

    @GetMapping
    PageResponse<OrderQueries.Summary> list(
            @RequestParam(required = false) UUID customerId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) Boolean needsAttention,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.find(new OrderQueries.Filter(customerId, status, needsAttention), page, size);
    }

    @GetMapping("/{id}")
    OrderViews.AdminDetail get(@PathVariable UUID id) {
        return views.forAdministrator(id);
    }
}
