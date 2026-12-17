package com.veyra.fulfillment.order;

import com.veyra.fulfillment.Address;
import com.veyra.fulfillment.order.FulfillmentOrder.Line;
import com.veyra.fulfillment.order.FulfillmentOrder.Shipment;
import com.veyra.fulfillment.order.FulfillmentOrder.Status;
import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.web.PageResponse;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class FulfillmentRepository {

    /** A row of the work queue. */
    record Summary(UUID id, UUID orderId, String orderNumber, UUID warehouseId, Status status, int itemCount,
            Instant createdAt) {
    }

    /** Every field may be null, meaning no restriction. */
    record Filter(UUID warehouseId, Status status, UUID orderId) {
    }

    private final JdbcClient jdbc;

    FulfillmentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return false if the order is already known. Waits for a simultaneous transaction that adds it. */
    boolean insertAssigned(UUID orderId, String orderNumber, UUID warehouseId, String recipient, Address address,
            List<Line> lines) {
        UUID id = Ids.next();
        int added = jdbc.sql("""
                insert into fulfillment_orders (id, order_id, order_number, warehouse_id, status, recipient, line1,
                                                line2, city, region, postal_code, country_code, correlation_id)
                values (:id, :orderId, :orderNumber, :warehouseId, 'ASSIGNED', :recipient, :line1, :line2, :city,
                        :region, :postalCode, :countryCode, :correlationId)
                on conflict (order_id) do nothing
                """)
                .param("id", id).param("orderId", orderId).param("orderNumber", orderNumber)
                .param("warehouseId", warehouseId).param("recipient", recipient)
                .param("line1", address.line1()).param("line2", address.line2()).param("city", address.city())
                .param("region", address.region()).param("postalCode", address.postalCode())
                .param("countryCode", address.countryCode()).param("correlationId", Correlation.current()).update();
        if (added == 1) {
            for (Line line : lines) {
                jdbc.sql("""
                        insert into fulfillment_lines (fulfillment_order_id, sku, quantity)
                        values (:id, :sku, :quantity)
                        """)
                        .param("id", id).param("sku", line.sku()).param("quantity", line.quantity()).update();
            }
        }
        return added == 1;
    }

    /** Remembers that the order must never be shipped. */
    void insertCancelled(UUID orderId) {
        jdbc.sql("""
                insert into fulfillment_orders (id, order_id, status, correlation_id)
                values (:id, :orderId, 'CANCELLED', :correlationId)
                on conflict (order_id) do nothing
                """)
                .param("id", Ids.next()).param("orderId", orderId).param("correlationId", Correlation.current())
                .update();
    }

    Optional<FulfillmentOrder> find(UUID id) {
        return jdbc.sql("select * from fulfillment_orders where id = :id and warehouse_id is not null")
                .param("id", id).query(this::withoutParts).optional().map(this::withParts);
    }

    /**
     * Locks the row until the transaction ends. The shipment is read by a later statement on
     * purpose: if this one had to wait for the lock, a join would still show the shipments from
     * before the wait, and an order that has just shipped would appear to have none.
     */
    Optional<FulfillmentOrder> findForUpdate(UUID id) {
        return jdbc.sql("select * from fulfillment_orders where id = :id and warehouse_id is not null for update")
                .param("id", id).query(this::withoutParts).optional().map(this::withParts);
    }

    Optional<FulfillmentOrder> findByOrderForUpdate(UUID orderId) {
        return jdbc.sql("select * from fulfillment_orders where order_id = :orderId for update")
                .param("orderId", orderId).query(this::withoutParts).optional().map(this::withParts);
    }

    /** Oldest first, because that is the order in which to work. */
    @Transactional(readOnly = true)
    PageResponse<Summary> list(Filter filter, int page, int size) {
        List<String> conditions = new ArrayList<>(List.of("f.warehouse_id is not null"));
        Map<String, Object> parameters = new HashMap<>();
        if (filter.warehouseId() != null) {
            conditions.add("f.warehouse_id = :warehouseId");
            parameters.put("warehouseId", filter.warehouseId());
        }
        if (filter.status() != null) {
            conditions.add("f.status = :status");
            parameters.put("status", filter.status().name());
        }
        if (filter.orderId() != null) {
            conditions.add("f.order_id = :orderId");
            parameters.put("orderId", filter.orderId());
        }
        String from = " from fulfillment_orders f where " + String.join(" and ", conditions);
        long total = jdbc.sql("select count(*)" + from).params(parameters).query(Long.class).single();

        parameters.put("limit", size);
        parameters.put("offset", (long) page * size);
        List<Summary> items = jdbc.sql("""
                select f.*, (select sum(l.quantity) from fulfillment_lines l
                             where l.fulfillment_order_id = f.id) as item_count
                """ + from + " order by f.created_at, f.id limit :limit offset :offset")
                .params(parameters)
                .query((row, number) -> new Summary(row.getObject("id", UUID.class),
                        row.getObject("order_id", UUID.class), row.getString("order_number"),
                        row.getObject("warehouse_id", UUID.class), Status.valueOf(row.getString("status")),
                        row.getInt("item_count"), instant(row, "created_at")))
                .list();
        return PageResponse.of(items, page, size, total);
    }

    void setStatus(UUID id, Status status) {
        jdbc.sql("""
                update fulfillment_orders
                   set status = :status, updated_at = now(),
                       started_at = case when :status = 'PICKING' then now() else started_at end,
                       packed_at = case when :status = 'PACKED' then now() else packed_at end
                 where id = :id
                """)
                .param("id", id).param("status", status.name()).update();
    }

    /** @return false if another shipment has this tracking number */
    boolean insertShipment(UUID fulfillmentId, String carrier, String trackingNumber) {
        return jdbc.sql("""
                insert into shipments (id, fulfillment_order_id, carrier, tracking_number)
                values (:id, :fulfillmentId, :carrier, :trackingNumber)
                on conflict (carrier, tracking_number) do nothing
                """)
                .param("id", Ids.next()).param("fulfillmentId", fulfillmentId).param("carrier", carrier)
                .param("trackingNumber", trackingNumber).update() == 1;
    }

    void setDelivered(UUID shipmentId) {
        jdbc.sql("update shipments set delivered_at = now() where id = :id").param("id", shipmentId).update();
    }

    private FulfillmentOrder withoutParts(ResultSet row, int number) throws SQLException {
        return new FulfillmentOrder(row.getObject("id", UUID.class), row.getObject("order_id", UUID.class),
                row.getString("order_number"), row.getObject("warehouse_id", UUID.class),
                Status.valueOf(row.getString("status")), row.getString("recipient"), Address.from(row), List.of(),
                null, row.getObject("correlation_id", UUID.class), instant(row, "created_at"),
                instant(row, "started_at"), instant(row, "packed_at"));
    }

    private FulfillmentOrder withParts(FulfillmentOrder order) {
        List<Line> lines = jdbc.sql("""
                select sku, quantity from fulfillment_lines where fulfillment_order_id = :id order by sku
                """)
                .param("id", order.id())
                .query((row, number) -> new Line(row.getString("sku"), row.getInt("quantity"))).list();
        Shipment shipment = jdbc.sql("select * from shipments where fulfillment_order_id = :id")
                .param("id", order.id())
                .query((row, number) -> new Shipment(row.getObject("id", UUID.class), row.getString("carrier"),
                        row.getString("tracking_number"), instant(row, "shipped_at"), instant(row, "delivered_at")))
                .optional().orElse(null);
        return new FulfillmentOrder(order.id(), order.orderId(), order.orderNumber(), order.warehouseId(),
                order.status(), order.recipient(), order.address(), lines, shipment, order.correlationId(),
                order.createdAt(), order.startedAt(), order.packedAt());
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime time = row.getObject(column, OffsetDateTime.class);
        return time == null ? null : time.toInstant();
    }
}
