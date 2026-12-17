package com.veyra.inventory.stock;

import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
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

@RestController
@RequestMapping("/api/v1")
class StockController {

    record SkuStock(String sku, long onHand, long reserved, long available, List<StockLevel> warehouses) {
    }

    private final StockQueries queries;
    private final AdjustmentService adjustments;
    private final TransferService transfers;

    StockController(StockQueries queries, AdjustmentService adjustments, TransferService transfers) {
        this.queries = queries;
        this.adjustments = adjustments;
        this.transfers = transfers;
    }

    @GetMapping("/inventory/{sku}")
    SkuStock bySku(@PathVariable String sku) {
        List<StockLevel> levels = queries.findBySku(sku);
        if (levels.isEmpty()) {
            throw ApiException.notFound("Stock of this SKU");
        }
        return new SkuStock(sku, levels.stream().mapToLong(StockLevel::onHand).sum(),
                levels.stream().mapToLong(StockLevel::reserved).sum(),
                levels.stream().mapToLong(StockLevel::available).sum(), levels);
    }

    @GetMapping("/warehouses/{id}/inventory")
    PageResponse<StockLevel> byWarehouse(@PathVariable UUID id,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return queries.findByWarehouse(id, page, size);
    }

    @PostMapping("/admin/inventory/adjustments")
    StockLevel adjust(@AuthenticationPrincipal Jwt token, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody AdjustmentRequest request) {
        return adjustments.adjust(actorId(token), key, request);
    }

    @PostMapping("/admin/inventory/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    Transfer dispatch(@AuthenticationPrincipal Jwt token, @RequestHeader("Idempotency-Key") UUID key,
            @Valid @RequestBody TransferRequest request) {
        return transfers.dispatch(actorId(token), key, request);
    }

    @PostMapping("/admin/inventory/transfers/{id}/receive")
    Transfer receive(@AuthenticationPrincipal Jwt token, @PathVariable UUID id) {
        return transfers.receive(actorId(token), id);
    }

    @GetMapping("/admin/inventory/transfers")
    PageResponse<Transfer> transfers(@RequestParam(required = false) Transfer.Status status,
            @RequestParam(defaultValue = "0") @Min(0) @Max(10_000) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return transfers.list(status, page, size);
    }

    private static UUID actorId(Jwt token) {
        return UUID.fromString(token.getSubject());
    }
}
