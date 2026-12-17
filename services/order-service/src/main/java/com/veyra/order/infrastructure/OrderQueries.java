package com.veyra.order.infrastructure;

import com.veyra.order.domain.Money;
import com.veyra.order.domain.OrderStatus;
import com.veyra.platform.web.PageResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Lists, and queries that depend on PostgreSQL. */
@Repository
public class OrderQueries {

    public record Summary(UUID id, String orderNumber, UUID customerId, OrderStatus status, Money total, int itemCount,
            Instant createdAt) {
    }

    /** Every field may be null, meaning no restriction. */
    public record Filter(UUID customerId, OrderStatus status, Boolean needsAttention) {
    }

    private final JdbcClient jdbc;

    OrderQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public String nextOrderNumber() {
        return "VYR-" + jdbc.sql("select nextval('order_number_seq')").query(Long.class).single();
    }

    /** Newest first. */
    @Transactional(readOnly = true)
    public PageResponse<Summary> find(Filter filter, int page, int size) {
        List<String> conditions = new ArrayList<>(List.of("true"));
        Map<String, Object> parameters = new HashMap<>();
        if (filter.customerId() != null) {
            conditions.add("o.customer_id = :customerId");
            parameters.put("customerId", filter.customerId());
        }
        if (filter.status() != null) {
            conditions.add("o.status = :status");
            parameters.put("status", filter.status().name());
        }
        if (filter.needsAttention() != null) {
            conditions.add("s.needs_attention = :needsAttention");
            parameters.put("needsAttention", filter.needsAttention());
        }
        String from = " from orders o join order_sagas s on s.order_id = o.id where "
                + String.join(" and ", conditions);
        long total = jdbc.sql("select count(*)" + from).params(parameters).query(Long.class).single();

        parameters.put("limit", size);
        parameters.put("offset", (long) page * size);
        List<Summary> items = jdbc.sql("""
                select o.id, o.order_number, o.customer_id, o.status, o.total_minor, o.currency, o.created_at,
                       (select sum(l.quantity) from order_lines l where l.order_id = o.id) as item_count
                """ + from + " order by o.created_at desc, o.id limit :limit offset :offset")
                .params(parameters)
                .query((row, number) -> new Summary(
                        row.getObject("id", UUID.class),
                        row.getString("order_number"),
                        row.getObject("customer_id", UUID.class),
                        OrderStatus.valueOf(row.getString("status")),
                        new Money(row.getLong("total_minor"), row.getString("currency")),
                        row.getInt("item_count"),
                        row.getObject("created_at", OffsetDateTime.class).toInstant()))
                .list();
        return PageResponse.of(items, page, size, total);
    }

    /**
     * Locks the order of one overdue saga, passing over those that another transaction is working
     * on. It locks the order and not the saga, because everything else locks the order first.
     */
    public Optional<UUID> lockNextOverdue(Instant now) {
        return jdbc.sql("""
                select o.id from order_sagas s join orders o on o.id = s.order_id
                where s.deadline_at <= :now
                order by s.deadline_at limit 1 for update of o skip locked
                """)
                .param("now", now.atOffset(ZoneOffset.UTC)).query(UUID.class).optional();
    }

    public double countNeedingAttention() {
        return jdbc.sql("select count(*) from order_sagas where needs_attention").query(Double.class).single();
    }
}
