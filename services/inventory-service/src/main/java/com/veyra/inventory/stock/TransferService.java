package com.veyra.inventory.stock;

import com.veyra.inventory.TransactionLock;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.web.ApiException;
import com.veyra.platform.web.PageResponse;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock leaves the source when it is dispatched and arrives at the target when it is received. */
@Service
class TransferService {

    private final JdbcClient jdbc;
    private final StockLedger ledger;
    private final StockQueries queries;
    private final AdjustmentService adjustments;
    private final TransactionLock locks;
    private final AuditLog audit;

    TransferService(JdbcClient jdbc, StockLedger ledger, StockQueries queries, AdjustmentService adjustments,
            TransactionLock locks, AuditLog audit) {
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.queries = queries;
        this.adjustments = adjustments;
        this.locks = locks;
        this.audit = audit;
    }

    /** @param id the client's idempotency key, which becomes the transfer's ID */
    @Transactional
    Transfer dispatch(UUID actorId, UUID id, TransferRequest request) {
        if (request.sourceWarehouseId().equals(request.targetWarehouseId())) {
            throw ApiException.badRequest("SAME_WAREHOUSE", "Source and target must be different warehouses.");
        }
        locks.acquire(id);
        Optional<Transfer> existing = find(id, "");
        if (existing.isPresent()) {
            if (!request.describes(existing.get())) {
                throw AdjustmentService.keyReused();
            }
            return existing.get();
        }

        queries.requireWarehouse(request.sourceWarehouseId());
        queries.requireWarehouse(request.targetWarehouseId());
        ledger.change(request.sourceWarehouseId(), request.sku(), -request.quantity(), 0,
                        new Movement(Movement.Type.TRANSFER_OUT, id, actorId, null))
                .orElseThrow(() -> adjustments.notEnough(request.sourceWarehouseId(), request.sku()));
        Transfer transfer = jdbc.sql("""
                insert into stock_transfers (id, sku, source_warehouse_id, target_warehouse_id, quantity, status)
                values (:id, :sku, :source, :target, :quantity, 'IN_TRANSIT')
                returning *
                """)
                .param("id", id).param("sku", request.sku())
                .param("source", request.sourceWarehouseId()).param("target", request.targetWarehouseId())
                .param("quantity", request.quantity())
                .query(Transfer::from).single();
        record(actorId, "TRANSFER_DISPATCHED", transfer);
        return transfer;
    }

    /** Repeating the call changes nothing. */
    @Transactional
    Transfer receive(UUID actorId, UUID id) {
        Transfer transfer = find(id, " for update").orElseThrow(() -> ApiException.notFound("The transfer"));
        if (transfer.status() == Transfer.Status.RECEIVED) {
            return transfer;
        }
        ledger.ensureItem(transfer.targetWarehouseId(), transfer.sku());
        ledger.change(transfer.targetWarehouseId(), transfer.sku(), transfer.quantity(), 0,
                new Movement(Movement.Type.TRANSFER_IN, id, actorId, null)).orElseThrow();
        Transfer received = jdbc.sql("""
                update stock_transfers set status = 'RECEIVED', received_at = now() where id = :id returning *
                """)
                .param("id", id).query(Transfer::from).single();
        record(actorId, "TRANSFER_RECEIVED", received);
        return received;
    }

    /** @param status null for all */
    @Transactional(readOnly = true)
    PageResponse<Transfer> list(Transfer.Status status, int page, int size) {
        List<String> statuses = status == null
                ? List.of(Transfer.Status.IN_TRANSIT.name(), Transfer.Status.RECEIVED.name())
                : List.of(status.name());
        long total = jdbc.sql("select count(*) from stock_transfers where status in (:statuses)")
                .param("statuses", statuses).query(Long.class).single();
        List<Transfer> items = jdbc.sql("""
                select * from stock_transfers where status in (:statuses)
                order by dispatched_at desc, id limit :limit offset :offset
                """)
                .param("statuses", statuses).param("limit", size).param("offset", (long) page * size)
                .query(Transfer::from).list();
        return PageResponse.of(items, page, size, total);
    }

    private Optional<Transfer> find(UUID id, String lock) {
        return jdbc.sql("select * from stock_transfers where id = :id" + lock)
                .param("id", id).query(Transfer::from).optional();
    }

    private void record(UUID actorId, String action, Transfer transfer) {
        audit.record(actorId, action, transfer.id(), Map.of(
                "sku", transfer.sku(), "quantity", transfer.quantity(),
                "from", transfer.sourceWarehouseId(), "to", transfer.targetWarehouseId()));
    }
}
