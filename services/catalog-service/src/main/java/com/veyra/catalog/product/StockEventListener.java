package com.veyra.catalog.product;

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

/** Needs no deduplication by event ID: the stock version already makes a repeated event harmless. */
@Component
class StockEventListener implements TopicListener {

    private static final String TOPIC = "veyra.inventory.stock.events";

    record StockLevelChanged(@NotNull UUID warehouseId, @NotBlank String sku, @NotNull Integer available,
            @NotNull Long stockVersion) {
    }

    private final MessageDispatcher dispatcher;
    private final Availability availability;
    private final Map<String, Consumer<Message>> handlers = Map.of("StockLevelChanged", this::stockLevelChanged);

    StockEventListener(MessageDispatcher dispatcher, Availability availability) {
        this.dispatcher = dispatcher;
        this.availability = availability;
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

    private void stockLevelChanged(Message message) {
        StockLevelChanged level = message.payload(1, StockLevelChanged.class);
        availability.update(level.warehouseId(), level.sku(), level.available(), level.stockVersion());
    }
}
