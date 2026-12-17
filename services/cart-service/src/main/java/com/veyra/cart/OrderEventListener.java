package com.veyra.cart;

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

/**
 * Deletes the cart once its order is confirmed, not when the order is placed: if payment fails,
 * the customer still has it. Needs no deduplication, because a cart ID is never used again.
 */
@Component
class OrderEventListener implements TopicListener {

    private static final String TOPIC = "veyra.order.events";

    record OrderConfirmed(@NotNull UUID customerId, @NotNull UUID cartId) {
    }

    private final MessageDispatcher dispatcher;
    private final CartStore carts;
    private final Map<String, Consumer<Message>> handlers = Map.of("OrderConfirmed", this::orderConfirmed);

    OrderEventListener(MessageDispatcher dispatcher, CartStore carts) {
        this.dispatcher = dispatcher;
        this.carts = carts;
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

    private void orderConfirmed(Message message) {
        OrderConfirmed order = message.payload(1, OrderConfirmed.class);
        carts.delete(order.customerId(), order.cartId());
    }
}
