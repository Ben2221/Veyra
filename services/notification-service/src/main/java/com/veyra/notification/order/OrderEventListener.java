package com.veyra.notification.order;

import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Learns from OrderCreated whom to write to. Payment and Fulfillment have their own topics, so
 * their events can arrive earlier; their emails wait until the contact is known.
 */
@Component
class OrderEventListener implements TopicListener {

    private static final String TOPIC = "veyra.order.events";

    record OrderCreated(@NotNull UUID orderId, @NotBlank String orderNumber, @NotBlank String contactEmail) {
    }

    record OrderConfirmed(@NotNull UUID orderId) {
    }

    record OrderCancelled(@NotNull UUID orderId, @NotNull Boolean refundRequired) {
    }

    record OrderFailed(@NotNull UUID orderId, @NotBlank String reason) {
    }

    private final MessageDispatcher dispatcher;
    private final NotificationRepository notifications;
    private final Map<String, Consumer<Message>> handlers;

    OrderEventListener(MessageDispatcher dispatcher, Inbox inbox, NotificationRepository notifications) {
        this.dispatcher = dispatcher;
        this.notifications = notifications;
        this.handlers = Map.of(
                "OrderCreated", inbox.once(this::created),
                "OrderConfirmed", inbox.once(this::confirmed),
                "OrderCancelled", inbox.once(this::cancelled),
                "OrderFailed", inbox.once(this::failed));
    }

    @Override
    public String topic() {
        return TOPIC;
    }

    @Override
    @KafkaListener(topics = TOPIC)
    public void receive(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record, handlers);
    }

    private void created(Message message) {
        OrderCreated event = message.payload(1, OrderCreated.class);
        notifications.saveContact(event.orderId(), event.orderNumber(), event.contactEmail());
    }

    private void confirmed(Message message) {
        notifications.add(message.payload(1, OrderConfirmed.class).orderId(), NotificationType.ORDER_CONFIRMED,
                Map.of());
    }

    private void cancelled(Message message) {
        OrderCancelled event = message.payload(1, OrderCancelled.class);
        notifications.add(event.orderId(), event.refundRequired()
                ? NotificationType.ORDER_CANCELLED_WITH_REFUND : NotificationType.ORDER_CANCELLED, Map.of());
    }

    private void failed(Message message) {
        OrderFailed event = message.payload(1, OrderFailed.class);
        notifications.add(event.orderId(), event.reason().equals("INVENTORY_UNAVAILABLE")
                ? NotificationType.ORDER_WITHOUT_STOCK : NotificationType.ORDER_NOT_PAID, Map.of());
    }
}
