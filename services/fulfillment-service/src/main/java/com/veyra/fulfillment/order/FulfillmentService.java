package com.veyra.fulfillment.order;

import com.veyra.fulfillment.Address;
import com.veyra.fulfillment.order.FulfillmentOrder.Line;
import com.veyra.fulfillment.order.FulfillmentOrder.Status;
import com.veyra.fulfillment.warehouse.WarehouseService;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.messaging.UnprocessableMessageException;
import com.veyra.platform.web.ApiException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decides whether an order ships or is cancelled. Every change first locks the order's row, so
 * when a shipment and a cancellation arrive together, the second one sees the result of the first.
 *
 * <p>Repeating any action has no further effect. A repeated command is answered again, because
 * the first answer may be what got lost.
 */
@Service
class FulfillmentService {

    private final FulfillmentRepository orders;
    private final WarehouseService warehouses;
    private final FulfillmentEvents events;
    private final AuditLog audit;

    FulfillmentService(FulfillmentRepository orders, WarehouseService warehouses, FulfillmentEvents events,
            AuditLog audit) {
        this.orders = orders;
        this.warehouses = warehouses;
        this.events = events;
        this.audit = audit;
    }

    // --- Commands of the Order Service

    @Transactional
    public void request(UUID orderId, String orderNumber, UUID warehouseId, String recipient, Address address,
            List<Line> lines) {
        // Inventory learns of warehouses from this service, so an unknown one means inconsistent data.
        if (!warehouses.exists(warehouseId)) {
            throw new UnprocessableMessageException("There is no warehouse " + warehouseId);
        }
        if (!orders.insertAssigned(orderId, orderNumber, warehouseId, recipient, address, lines)) {
            events.announce(orders.findByOrderForUpdate(orderId).orElseThrow());
        }
    }

    @Transactional
    public void cancel(UUID orderId) {
        // Only has an effect if the request has not arrived yet. It is refused when it does.
        orders.insertCancelled(orderId);
        FulfillmentOrder order = orders.findByOrderForUpdate(orderId).orElseThrow();
        switch (order.status()) {
            case ASSIGNED, PICKING, PACKED -> {
                orders.setStatus(order.id(), Status.CANCELLED);
                events.cancelled(order);
            }
            case CANCELLED -> events.cancelled(order);
            case SHIPPED, DELIVERED -> events.cancellationRejected(order);
        }
    }

    // --- Warehouse staff

    @Transactional
    public FulfillmentOrder pick(UUID actorId, UUID id) {
        return advance(actorId, id, Status.ASSIGNED, Status.PICKING);
    }

    @Transactional
    public FulfillmentOrder pack(UUID actorId, UUID id) {
        return advance(actorId, id, Status.PICKING, Status.PACKED);
    }

    /** The point of no return: from here on the order can no longer be cancelled. */
    @Transactional
    public FulfillmentOrder ship(UUID actorId, UUID id, String carrier, String trackingNumber) {
        FulfillmentOrder order = lock(id);
        if (order.shipment() != null) {
            if (order.shipment().carrier().equals(carrier)
                    && order.shipment().trackingNumber().equals(trackingNumber)) {
                return order;
            }
            throw wrongState(order);
        }
        if (order.status() == Status.PACKED && !orders.insertShipment(id, carrier, trackingNumber)) {
            throw ApiException.conflict("TRACKING_NUMBER_USED", "Another shipment has this tracking number.");
        }
        return advance(actorId, id, Status.PACKED, Status.SHIPPED);
    }

    @Transactional
    public FulfillmentOrder deliver(UUID actorId, UUID id) {
        FulfillmentOrder order = lock(id);
        if (order.status() == Status.SHIPPED) {
            orders.setDelivered(order.shipment().id());
        }
        return advance(actorId, id, Status.SHIPPED, Status.DELIVERED);
    }

    private FulfillmentOrder advance(UUID actorId, UUID id, Status from, Status to) {
        FulfillmentOrder order = lock(id);
        if (order.status() == to) {
            return order;
        }
        if (order.status() != from) {
            throw wrongState(order);
        }
        orders.setStatus(id, to);
        FulfillmentOrder changed = lock(id);
        // Continues the flow of the customer's order instead of starting one for this request.
        Correlation.with(order.correlationId(), () -> {
            events.changed(changed);
            audit.record(actorId, "FULFILLMENT_" + to, id, Map.of("orderId", order.orderId()));
        });
        return changed;
    }

    private FulfillmentOrder lock(UUID id) {
        return orders.findForUpdate(id).orElseThrow(() -> ApiException.notFound("The fulfillment order"));
    }

    private static ApiException wrongState(FulfillmentOrder order) {
        return ApiException.conflict("INVALID_FULFILLMENT_STATE",
                "This is not possible while the order is " + order.status() + ".");
    }
}
