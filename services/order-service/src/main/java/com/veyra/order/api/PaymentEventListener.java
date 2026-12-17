package com.veyra.order.api;

import com.veyra.order.application.OrderSagaService;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Passes Payment's replies to the saga. RefundInitiated is of no interest to it. */
@Component
class PaymentEventListener implements TopicListener {

    private static final String TOPIC = "veyra.payment.events";

    record PaymentInitiated(@NotNull UUID orderId, @NotNull UUID paymentId) {
    }

    record PaymentSucceeded(@NotNull UUID orderId, @NotNull UUID paymentId) {
    }

    record PaymentFailed(@NotNull UUID orderId, @NotNull String reason) {
    }

    record RefundCompleted(@NotNull UUID orderId, @NotNull UUID refundId) {
    }

    record RefundFailed(@NotNull UUID orderId, @NotNull UUID refundId, @NotNull String reason) {
    }

    private final MessageDispatcher dispatcher;
    private final OrderSagaService saga;
    private final Map<String, Consumer<Message>> handlers;

    PaymentEventListener(MessageDispatcher dispatcher, Inbox inbox, OrderSagaService saga) {
        this.dispatcher = dispatcher;
        this.saga = saga;
        this.handlers = Map.of(
                "PaymentInitiated", inbox.once(this::initiated),
                "PaymentSucceeded", inbox.once(this::succeeded),
                "PaymentFailed", inbox.once(this::failed),
                "RefundCompleted", inbox.once(this::refundCompleted),
                "RefundFailed", inbox.once(this::refundFailed));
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

    private void initiated(Message message) {
        PaymentInitiated event = message.payload(1, PaymentInitiated.class);
        saga.paymentInitiated(event.orderId(), event.paymentId(), message.eventId());
    }

    private void succeeded(Message message) {
        PaymentSucceeded event = message.payload(1, PaymentSucceeded.class);
        saga.paymentSucceeded(event.orderId(), event.paymentId(), message.eventId());
    }

    private void failed(Message message) {
        PaymentFailed event = message.payload(1, PaymentFailed.class);
        saga.paymentFailed(event.orderId(), event.reason(), message.eventId());
    }

    private void refundCompleted(Message message) {
        RefundCompleted event = message.payload(1, RefundCompleted.class);
        saga.refundCompleted(event.orderId(), event.refundId(), message.eventId());
    }

    private void refundFailed(Message message) {
        RefundFailed event = message.payload(1, RefundFailed.class);
        saga.refundFailed(event.orderId(), event.refundId(), event.reason());
    }
}
