package com.veyra.fulfillment.order;

import com.veyra.fulfillment.order.FulfillmentOrder.Shipment;
import com.veyra.platform.messaging.Outbox;
import java.time.Instant;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/fulfillment. */
@Component
class FulfillmentEvents {

    private static final String TOPIC = "veyra.fulfillment.events";

    record FulfillmentStarted(UUID orderId, UUID fulfillmentId, UUID warehouseId, Instant startedAt) {
    }

    record FulfillmentCancelled(UUID orderId, UUID fulfillmentId) {
    }

    record FulfillmentCancellationRejected(UUID orderId, UUID fulfillmentId, UUID shipmentId) {
    }

    record ShipmentCreated(UUID orderId, UUID fulfillmentId, UUID shipmentId, UUID warehouseId, String carrier,
            String trackingNumber, Instant shippedAt) {
    }

    record ShipmentDelivered(UUID orderId, UUID shipmentId, Instant deliveredAt) {
    }

    private final Outbox outbox;

    FulfillmentEvents(Outbox outbox) {
        this.outbox = outbox;
    }

    /** Announces the step that the order has just reached. */
    void changed(FulfillmentOrder order) {
        switch (order.status()) {
            case PICKING -> started(order);
            case SHIPPED -> shipped(order);
            case DELIVERED -> delivered(order);
            case CANCELLED -> cancelled(order);
            // Of no interest outside the warehouse.
            case ASSIGNED, PACKED -> { }
        }
    }

    /** Tells everything again that the Order Service needs to catch up. Consumers ignore what they know. */
    void announce(FulfillmentOrder order) {
        switch (order.status()) {
            case ASSIGNED -> { }
            case PICKING, PACKED -> started(order);
            case SHIPPED -> {
                started(order);
                shipped(order);
            }
            case DELIVERED -> {
                started(order);
                shipped(order);
                delivered(order);
            }
            case CANCELLED -> cancelled(order);
        }
    }

    void cancelled(FulfillmentOrder order) {
        publish(order, order.id(), "FulfillmentCancelled", new FulfillmentCancelled(order.orderId(), order.id()));
    }

    void cancellationRejected(FulfillmentOrder order) {
        publish(order, order.id(), "FulfillmentCancellationRejected", new FulfillmentCancellationRejected(
                order.orderId(), order.id(), order.shipment().id()));
    }

    private void started(FulfillmentOrder order) {
        publish(order, order.id(), "FulfillmentStarted", new FulfillmentStarted(order.orderId(), order.id(),
                order.warehouseId(), order.startedAt()));
    }

    private void shipped(FulfillmentOrder order) {
        Shipment shipment = order.shipment();
        publish(order, shipment.id(), "ShipmentCreated", new ShipmentCreated(order.orderId(), order.id(),
                shipment.id(), order.warehouseId(), shipment.carrier(), shipment.trackingNumber(),
                shipment.shippedAt()));
    }

    private void delivered(FulfillmentOrder order) {
        Shipment shipment = order.shipment();
        publish(order, shipment.id(), "ShipmentDelivered",
                new ShipmentDelivered(order.orderId(), shipment.id(), shipment.deliveredAt()));
    }

    private void publish(FulfillmentOrder order, UUID aggregateId, String type, Object payload) {
        outbox.publish(TOPIC, order.orderId(), aggregateId, type, 1, payload);
    }
}
