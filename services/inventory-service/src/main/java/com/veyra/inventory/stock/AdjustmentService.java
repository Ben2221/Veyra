package com.veyra.inventory.stock;

import com.veyra.inventory.TransactionLock;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class AdjustmentService {

    private final StockLedger ledger;
    private final StockQueries queries;
    private final TransactionLock locks;
    private final AuditLog audit;

    AdjustmentService(StockLedger ledger, StockQueries queries, TransactionLock locks, AuditLog audit) {
        this.ledger = ledger;
        this.queries = queries;
        this.locks = locks;
        this.audit = audit;
    }

    /** @param id the client's idempotency key: a repeated request must not count a delivery twice */
    @Transactional
    StockLevel adjust(UUID actorId, UUID id, AdjustmentRequest request) {
        if (request.quantityDelta() == 0) {
            throw ApiException.badRequest("INVALID_QUANTITY", "The quantity must not be zero.");
        }
        locks.acquire(id);
        var requested = new StockQueries.RecordedAdjustment(request.warehouseId(), request.sku(),
                request.quantityDelta(), request.reason().name());
        Optional<StockQueries.RecordedAdjustment> recorded = queries.findAdjustment(id);
        if (recorded.isPresent()) {
            if (!recorded.get().equals(requested)) {
                throw keyReused();
            }
            return queries.find(request.warehouseId(), request.sku()).orElseThrow();
        }

        queries.requireWarehouse(request.warehouseId());
        if (request.quantityDelta() > 0) {
            ledger.ensureItem(request.warehouseId(), request.sku());
        }
        StockLevel level = ledger.change(request.warehouseId(), request.sku(), request.quantityDelta(), 0,
                        new Movement(Movement.Type.ADJUSTMENT, id, actorId, request.reason().name()))
                .orElseThrow(() -> notEnough(request.warehouseId(), request.sku()));
        audit.record(actorId, "STOCK_ADJUSTED", level.id(), Map.of(
                "sku", level.sku(), "warehouseId", level.warehouseId(), "reason", request.reason(),
                "before", level.onHand() - request.quantityDelta(), "after", level.onHand()));
        return level;
    }

    ApiException notEnough(UUID warehouseId, String sku) {
        return queries.find(warehouseId, sku)
                .map(level -> ApiException.conflict("INSUFFICIENT_STOCK",
                        "Only " + level.available() + " units are not reserved."))
                .orElseGet(() -> ApiException.notFound("Stock of this SKU at this warehouse"));
    }

    static ApiException keyReused() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                "The idempotency key was used for a different request.");
    }
}
