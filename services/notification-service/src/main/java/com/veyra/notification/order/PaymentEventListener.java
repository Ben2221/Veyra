package com.veyra.notification.order;

import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** A failed payment needs no email of its own, because OrderFailed or OrderCancelled follows. */
@Component
class PaymentEventListener implements TopicListener {

    private static final String TOPIC = "veyra.payment.events";

    record PaymentSucceeded(@NotNull UUID orderId, @NotNull @Valid Money amount) {
    }

    record RefundCompleted(@NotNull UUID orderId, @NotNull @Valid Money amount) {
    }

    private final MessageDispatcher dispatcher;
    private final NotificationRepository notifications;
    private final Map<String, Consumer<Message>> handlers;

    PaymentEventListener(MessageDispatcher dispatcher, Inbox inbox, NotificationRepository notifications) {
        this.dispatcher = dispatcher;
        this.notifications = notifications;
        this.handlers = Map.of(
                "PaymentSucceeded", inbox.once(this::succeeded),
                "RefundCompleted", inbox.once(this::refunded));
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

    private void succeeded(Message message) {
        PaymentSucceeded event = message.payload(1, PaymentSucceeded.class);
        notifications.add(event.orderId(), NotificationType.PAYMENT_RECEIVED,
                Map.of("amount", event.amount().readable()));
    }

    private void refunded(Message message) {
        RefundCompleted event = message.payload(1, RefundCompleted.class);
        notifications.add(event.orderId(), NotificationType.REFUND_COMPLETED,
                Map.of("amount", event.amount().readable()));
    }
}
