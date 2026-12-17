package com.veyra.fulfillment.warehouse;

import com.veyra.fulfillment.warehouse.WarehouseRepository.Announced;
import com.veyra.platform.Ids;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Outbox;
import com.veyra.platform.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Owns the warehouses and tells other services about them. */
@Service
public class WarehouseService {

    private static final String TOPIC = "veyra.fulfillment.warehouse.events";

    /** Contract: contracts/messages/fulfillment. */
    record WarehouseUpdated(UUID warehouseId, String code, String name, boolean active, int priority,
            int dailyCapacity, int openOrders, long version) {
    }

    private final WarehouseRepository warehouses;
    private final Outbox outbox;
    private final AuditLog audit;

    WarehouseService(WarehouseRepository warehouses, Outbox outbox, AuditLog audit) {
        this.warehouses = warehouses;
        this.outbox = outbox;
        this.audit = audit;
    }

    List<Warehouse> list() {
        return warehouses.list();
    }

    public boolean exists(UUID id) {
        return warehouses.find(id).isPresent();
    }

    @Transactional
    Warehouse create(UUID actorId, String code, WarehouseDetails details) {
        Announced created = warehouses.insert(Ids.next(), code, details).orElseThrow(() ->
                ApiException.conflict("WAREHOUSE_CODE_USED", "Another warehouse has the code " + code + "."));
        announce(created);
        audit.record(actorId, "WAREHOUSE_CREATED", created.warehouse().id(), Map.of("new", created.warehouse()));
        return created.warehouse();
    }

    /** An inactive warehouse gets no new orders, but ships those it already has. */
    @Transactional
    Warehouse update(UUID actorId, UUID id, long version, WarehouseDetails details) {
        Warehouse before = warehouses.find(id).orElseThrow(() -> ApiException.notFound("The warehouse"));
        Announced changed = warehouses.update(id, version, details).orElseThrow(() -> ApiException.conflict(
                "VERSION_CONFLICT", "The resource was changed by someone else. Reload it and try again."));
        announce(changed);
        audit.record(actorId, "WAREHOUSE_CHANGED", id, Map.of("old", before, "new", changed.warehouse()));
        return changed.warehouse();
    }

    /**
     * Inventory uses the load to choose a warehouse. Counting it in every order's transaction would
     * make all orders of a warehouse wait for each other, and a few seconds of delay do no harm.
     */
    @Transactional
    @Scheduled(fixedDelayString = "${veyra.fulfillment.load-interval}")
    public void announceLoad() {
        warehouses.refreshLoad().forEach(this::announce);
    }

    private void announce(Announced announced) {
        Warehouse warehouse = announced.warehouse();
        outbox.publish(TOPIC, warehouse.id(), warehouse.id(), "WarehouseUpdated", 1, new WarehouseUpdated(
                warehouse.id(), warehouse.code(), warehouse.name(), warehouse.active(), warehouse.priority(),
                warehouse.dailyCapacity(), warehouse.openOrders(), announced.eventVersion()));
    }
}
