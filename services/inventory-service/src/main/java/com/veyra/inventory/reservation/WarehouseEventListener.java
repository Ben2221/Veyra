package com.veyra.inventory.reservation;

import com.veyra.platform.messaging.Message;
import com.veyra.platform.messaging.MessageDispatcher;
import com.veyra.platform.messaging.TopicListener;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Keeps the copy of Fulfillment's warehouses, which decides where stock is reserved. Needs no
 * deduplication by event ID: the version already makes a repeated or outdated event harmless.
 */
@Component
class WarehouseEventListener implements TopicListener {

    private static final String TOPIC = "veyra.fulfillment.warehouse.events";

    record WarehouseUpdated(@NotNull UUID warehouseId, @NotBlank String code, @NotBlank String name,
            @NotNull Boolean active, @NotNull @Min(0) Integer priority, @NotNull @Min(0) Integer dailyCapacity,
            @NotNull @Min(0) Integer openOrders, @NotNull Long version) {
    }

    private final MessageDispatcher dispatcher;
    private final JdbcClient jdbc;
    private final Map<String, Consumer<Message>> handlers = Map.of("WarehouseUpdated", this::updated);

    WarehouseEventListener(MessageDispatcher dispatcher, JdbcClient jdbc) {
        this.dispatcher = dispatcher;
        this.jdbc = jdbc;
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

    private void updated(Message message) {
        WarehouseUpdated event = message.payload(1, WarehouseUpdated.class);
        jdbc.sql("""
                insert into warehouses_ref (id, code, name, active, priority, daily_capacity, open_orders, version)
                values (:id, :code, :name, :active, :priority, :dailyCapacity, :openOrders, :version)
                on conflict (id) do update
                   set code = excluded.code, name = excluded.name, active = excluded.active,
                       priority = excluded.priority, daily_capacity = excluded.daily_capacity,
                       open_orders = excluded.open_orders, version = excluded.version, updated_at = now()
                 where warehouses_ref.version < excluded.version
                """)
                .param("id", event.warehouseId()).param("code", event.code()).param("name", event.name())
                .param("active", event.active()).param("priority", event.priority())
                .param("dailyCapacity", event.dailyCapacity()).param("openOrders", event.openOrders())
                .param("version", event.version()).update();
    }
}
