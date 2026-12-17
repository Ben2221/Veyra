package com.veyra.analytics.projection;

import com.veyra.analytics.projection.Projections.Line;
import com.veyra.analytics.projection.Projections.Variant;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** One listener per topic. The payloads name only the fields that a report needs, and no personal data. */
final class EventListeners {

    private EventListeners() {
    }

    private abstract static class Listener implements TopicListener {

        private final String topic;
        private final MessageDispatcher dispatcher;

        Listener(String topic, MessageDispatcher dispatcher) {
            this.topic = topic;
            this.dispatcher = dispatcher;
        }

        abstract Map<String, Consumer<Message>> handlers();

        @Override
        public String topic() {
            return topic;
        }

        @Override
        @KafkaListener(topics = "#{__listener.topic()}")
        public void receive(ConsumerRecord<String, String> record) {
            dispatcher.dispatch(record, handlers());
        }
    }

    @Component
    static class Orders extends Listener {

        record OrderLine(@NotBlank String sku, @NotBlank String productName, int quantity,
                @NotNull @Valid Money unitPrice) {
        }

        record OrderCreated(@NotNull UUID orderId, @NotNull @Valid Money total,
                @NotEmpty List<@NotNull @Valid OrderLine> lines) {
        }

        record OrderConfirmed(@NotNull UUID orderId, @NotNull Instant confirmedAt) {
        }

        record OrderCancelled(@NotNull UUID orderId) {
        }

        record OrderFailed(@NotNull UUID orderId, @NotBlank String reason) {
        }

        private final Projections projections;
        private final TransactionTemplate transaction;
        private final Map<String, Consumer<Message>> handlers = Map.of("OrderCreated", this::created,
                "OrderConfirmed", this::confirmed, "OrderCancelled", this::cancelled, "OrderFailed", this::failed);

        Orders(MessageDispatcher dispatcher, Projections projections, TransactionTemplate transaction) {
            super("veyra.order.events", dispatcher);
            this.projections = projections;
            this.transaction = transaction;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void created(Message message) {
            OrderCreated event = message.payload(1, OrderCreated.class);
            List<Line> lines = event.lines().stream()
                    .map(line -> new Line(line.sku(), line.productName(), line.quantity(), line.unitPrice())).toList();
            // Together, so that no report counts an order without its lines.
            transaction.executeWithoutResult(status -> {
                projections.recordOrder(event.orderId(), Map.of("placed_at", message.occurredAt(),
                        "currency", event.total().currency(), "total_minor", event.total().amountMinor()));
                projections.recordLines(event.orderId(), lines);
            });
        }

        private void confirmed(Message message) {
            OrderConfirmed event = message.payload(1, OrderConfirmed.class);
            projections.recordOrder(event.orderId(), Map.of("confirmed_at", event.confirmedAt()));
        }

        private void cancelled(Message message) {
            projections.recordOrder(message.payload(1, OrderCancelled.class).orderId(),
                    Map.of("cancelled_at", message.occurredAt()));
        }

        private void failed(Message message) {
            OrderFailed event = message.payload(1, OrderFailed.class);
            projections.recordOrder(event.orderId(),
                    Map.of("failed_at", message.occurredAt(), "failure_reason", event.reason()));
        }
    }

    @Component
    static class Payments extends Listener {

        record PaymentSucceeded(@NotNull UUID orderId, @NotNull @Valid Money amount, @NotNull Instant paidAt) {
        }

        record RefundCompleted(@NotNull UUID orderId, @NotNull @Valid Money amount, @NotNull Instant completedAt) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("PaymentSucceeded", this::succeeded,
                "RefundCompleted", this::refunded);

        Payments(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.payment.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void succeeded(Message message) {
            PaymentSucceeded event = message.payload(1, PaymentSucceeded.class);
            projections.recordOrder(event.orderId(), Map.of("paid_at", event.paidAt(),
                    "currency", event.amount().currency(), "paid_minor", event.amount().amountMinor()));
        }

        private void refunded(Message message) {
            RefundCompleted event = message.payload(1, RefundCompleted.class);
            projections.recordOrder(event.orderId(), Map.of("refunded_at", event.completedAt(),
                    "currency", event.amount().currency(), "refunded_minor", event.amount().amountMinor()));
        }
    }

    @Component
    static class Shipments extends Listener {

        record FulfillmentStarted(@NotNull UUID orderId, @NotNull UUID warehouseId, @NotNull Instant startedAt) {
        }

        record ShipmentCreated(@NotNull UUID orderId, @NotNull UUID warehouseId, @NotNull Instant shippedAt) {
        }

        record ShipmentDelivered(@NotNull UUID orderId, @NotNull Instant deliveredAt) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("FulfillmentStarted", this::started,
                "ShipmentCreated", this::shipped, "ShipmentDelivered", this::delivered);

        Shipments(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.fulfillment.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void started(Message message) {
            FulfillmentStarted event = message.payload(1, FulfillmentStarted.class);
            projections.recordOrder(event.orderId(),
                    Map.of("warehouse_id", event.warehouseId(), "started_at", event.startedAt()));
        }

        private void shipped(Message message) {
            ShipmentCreated event = message.payload(1, ShipmentCreated.class);
            projections.recordOrder(event.orderId(),
                    Map.of("warehouse_id", event.warehouseId(), "shipped_at", event.shippedAt()));
        }

        private void delivered(Message message) {
            ShipmentDelivered event = message.payload(1, ShipmentDelivered.class);
            projections.recordOrder(event.orderId(), Map.of("delivered_at", event.deliveredAt()));
        }
    }

    @Component
    static class Reservations extends Listener {

        record Unavailable(@NotNull UUID orderId, @NotNull List<@NotBlank String> unavailableSkus) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("InventoryReservationFailed", this::short_,
                "InventoryCommitFailed", this::short_);

        Reservations(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.inventory.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void short_(Message message) {
            Unavailable event = message.payload(1, Unavailable.class);
            projections.recordShortage(event.orderId(), event.unavailableSkus(), message.occurredAt());
        }
    }

    @Component
    static class Stock extends Listener {

        record StockLevelChanged(@NotNull UUID warehouseId, @NotBlank String sku, @NotNull Integer onHand,
                @NotNull Integer reserved, @NotNull Long stockVersion) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("StockLevelChanged", this::changed);

        Stock(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.inventory.stock.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void changed(Message message) {
            StockLevelChanged event = message.payload(1, StockLevelChanged.class);
            projections.recordStock(event.warehouseId(), event.sku(), event.onHand(), event.reserved(),
                    event.stockVersion());
        }
    }

    @Component
    static class Warehouses extends Listener {

        record WarehouseUpdated(@NotNull UUID warehouseId, @NotBlank String code, @NotBlank String name,
                @NotNull Boolean active, @NotNull Integer dailyCapacity, @NotNull Integer openOrders,
                @NotNull Long version) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("WarehouseUpdated", this::updated);

        Warehouses(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.fulfillment.warehouse.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void updated(Message message) {
            WarehouseUpdated event = message.payload(1, WarehouseUpdated.class);
            projections.recordWarehouse(event.warehouseId(), event.code(), event.name(), event.active(),
                    event.dailyCapacity(), event.openOrders(), event.version());
        }
    }

    @Component
    static class Products extends Listener {

        record ProductVariant(@NotBlank String sku) {
        }

        record Product(@NotNull UUID productId, @NotBlank String name, @NotBlank String status, @NotNull Long version,
                @NotEmpty List<@NotNull @Valid ProductVariant> variants) {
        }

        private final Projections projections;
        private final Map<String, Consumer<Message>> handlers = Map.of("ProductCreated", this::changed,
                "ProductUpdated", this::changed);

        Products(MessageDispatcher dispatcher, Projections projections) {
            super("veyra.catalog.events", dispatcher);
            this.projections = projections;
        }

        @Override
        Map<String, Consumer<Message>> handlers() {
            return handlers;
        }

        private void changed(Message message) {
            Product event = message.payload(1, Product.class);
            projections.recordProduct(event.productId(), event.name(), event.status(), event.version(),
                    event.variants().stream().map(variant -> new Variant(variant.sku())).toList());
        }
    }
}
