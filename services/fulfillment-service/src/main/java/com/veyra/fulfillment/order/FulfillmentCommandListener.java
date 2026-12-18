package com.veyra.fulfillment.order;

import com.veyra.fulfillment.Address;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import com.veyra.platform.messaging.UnprocessableMessageException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Carries out the Order Service's commands. */
@Component
class FulfillmentCommandListener implements TopicListener {

    private static final String TOPIC = "veyra.fulfillment.commands";

    record Line(@NotBlank String sku, @Min(1) int quantity) {
    }

    record Destination(@NotBlank String recipient, @NotBlank String line1, String line2, @NotBlank String city,
            String region, @NotBlank String postalCode, @NotBlank String countryCode) {
    }

    record FulfillmentRequested(@NotNull UUID orderId, @NotBlank String orderNumber, @NotNull UUID warehouseId,
            @NotNull @Valid Destination shippingAddress, @NotEmpty List<@NotNull @Valid Line> lines) {
    }

    record CancelFulfillment(@NotNull UUID orderId) {
    }

    private final MessageDispatcher dispatcher;
    private final FulfillmentService service;
    private final Map<String, Consumer<Message>> handlers;

    FulfillmentCommandListener(MessageDispatcher dispatcher, Inbox inbox, FulfillmentService service) {
        this.dispatcher = dispatcher;
        this.service = service;
        this.handlers = Map.of(
                "FulfillmentRequested", inbox.once(this::request),
                "CancelFulfillment", inbox.once(this::cancel));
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

    private void request(Message message) {
        FulfillmentRequested command = message.payload(1, FulfillmentRequested.class);
        Destination to = command.shippingAddress();
        service.request(command.orderId(), command.orderNumber(), command.warehouseId(), to.recipient(),
                new Address(to.line1(), to.line2(), to.city(), to.region(), to.postalCode(), to.countryCode()),
                command.lines().stream()
                        .map(line -> new FulfillmentOrder.Line(line.sku(), line.quantity())).toList());
    }

    private void cancel(Message message) {
        service.cancel(message.payload(1, CancelFulfillment.class).orderId());
    }
}
