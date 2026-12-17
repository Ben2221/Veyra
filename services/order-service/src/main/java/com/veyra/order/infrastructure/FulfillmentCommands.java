package com.veyra.order.infrastructure;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.veyra.order.domain.Address;
import com.veyra.order.domain.Order;
import com.veyra.platform.messaging.Outbox;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Contracts: contracts/messages/fulfillment. */
@Component
public class FulfillmentCommands {

    private static final String TOPIC = "veyra.fulfillment.commands";

    record Line(String sku, int quantity) {
    }

    /** The contract has no null values, so an absent second line or region is left out. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Destination(String recipient, String line1, String line2, String city, String region, String postalCode,
            String countryCode) {
    }

    record FulfillmentRequested(UUID orderId, String orderNumber, UUID warehouseId, Destination shippingAddress,
            List<Line> lines) {
    }

    record CancelFulfillment(UUID orderId) {
    }

    private final Outbox outbox;

    FulfillmentCommands(Outbox outbox) {
        this.outbox = outbox;
    }

    /** @param warehouseId where Inventory holds the stock of the order */
    public void request(Order order, UUID warehouseId) {
        Address to = order.getShippingAddress();
        List<Line> lines = order.getLines().stream()
                .map(line -> new Line(line.getSku(), line.getQuantity())).toList();
        publish(order, "FulfillmentRequested", new FulfillmentRequested(order.getId(), order.getOrderNumber(),
                warehouseId, new Destination(to.recipient(), to.line1(), to.line2(), to.city(), to.region(),
                to.postalCode(), to.countryCode()), lines));
    }

    public void cancel(Order order) {
        publish(order, "CancelFulfillment", new CancelFulfillment(order.getId()));
    }

    private void publish(Order order, String type, Object payload) {
        outbox.publish(TOPIC, order.getId(), order.getId(), type, 1, payload);
    }
}
