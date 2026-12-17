package com.veyra.payment.payment;

import com.veyra.payment.Money;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import com.veyra.platform.messaging.UnprocessableMessageException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Records the Order Service's commands. The provider is contacted afterwards, by the worker. */
@Component
class PaymentCommandListener implements TopicListener {

    private static final String TOPIC = "veyra.payment.commands";

    record InitiatePayment(@NotNull UUID orderId, @NotNull UUID customerId, @NotNull @Valid Money amount,
            @NotNull Instant payBefore) {
    }

    record CancelPayment(@NotNull UUID orderId, @NotNull Payment.CancelReason reason) {
    }

    record RefundPayment(@NotNull UUID orderId, @NotNull UUID refundId, @NotNull @Valid Money amount,
            @NotBlank String reason) {
    }

    private final MessageDispatcher dispatcher;
    private final PaymentService payments;
    private final Map<String, Consumer<Message>> handlers;

    PaymentCommandListener(MessageDispatcher dispatcher, Inbox inbox, PaymentService payments) {
        this.dispatcher = dispatcher;
        this.payments = payments;
        this.handlers = Map.of(
                "InitiatePayment", inbox.once(this::initiate),
                "CancelPayment", inbox.once(this::cancel),
                "RefundPayment", inbox.once(this::refund));
    }

    @Override
    public String topic() {
        return TOPIC;
    }

    @Override
    @KafkaListener(topics = TOPIC)
    public void receive(ConsumerRecord<String, String> record) {
        if (!dispatcher.dispatch(record, handlers)) {
            throw new UnprocessableMessageException("Unknown command");
        }
    }

    private void initiate(Message message) {
        InitiatePayment command = message.payload(1, InitiatePayment.class);
        payments.initiate(command.orderId(), command.customerId(), command.amount(), command.payBefore());
    }

    private void cancel(Message message) {
        CancelPayment command = message.payload(1, CancelPayment.class);
        payments.cancel(command.orderId(), command.reason());
    }

    private void refund(Message message) {
        RefundPayment command = message.payload(1, RefundPayment.class);
        payments.refund(command.orderId(), command.refundId(), command.amount(), command.reason());
    }
}
