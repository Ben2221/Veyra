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

@Component
class ShipmentEventListener implements TopicListener {

    private static final String TOPIC = "veyra.fulfillment.events";

    record ShipmentCreated(@NotNull UUID orderId, @NotBlank String carrier, @NotBlank String trackingNumber) {
    }

    record ShipmentDelivered(@NotNull UUID orderId) {
    }

    private final MessageDispatcher dispatcher;
    private final NotificationRepository notifications;
    private final Map<String, Consumer<Message>> handlers;

    ShipmentEventListener(MessageDispatcher dispatcher, Inbox inbox, NotificationRepository notifications) {
        this.dispatcher = dispatcher;
        this.notifications = notifications;
        this.handlers = Map.of(
                "ShipmentCreated", inbox.once(this::shipped),
                "ShipmentDelivered", inbox.once(this::delivered));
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

    private void shipped(Message message) {
        ShipmentCreated event = message.payload(1, ShipmentCreated.class);
        notifications.add(event.orderId(), NotificationType.ORDER_SHIPPED,
                Map.of("carrier", event.carrier(), "trackingNumber", event.trackingNumber()));
    }

    private void delivered(Message message) {
        notifications.add(message.payload(1, ShipmentDelivered.class).orderId(), NotificationType.ORDER_DELIVERED,
                Map.of());
    }
}
