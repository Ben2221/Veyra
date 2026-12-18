package com.veyra.analytics.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Amounts of different currencies are never added up. */
@Repository
public class Reports {

    /** @param orders how many orders were paid that day */
    record DailyRevenue(LocalDate date, String currency, long orders, long grossMinor, long refundedMinor,
            long netMinor) {
    }

    /** What has become of the orders that were placed in the range. Later states include earlier ones. */
    record OrderStatistics(long placed, long paid, long confirmed, long shipped, long delivered, long cancelled,
            long failed, long refunded, Map<String, Long> failureReasons) {
    }

    /** @param productId null if Catalog has never announced the product */
    record ProductPerformance(String sku, UUID productId, String name, String currency, long unitsSold,
            long revenueMinor, long unitsRefunded) {
    }

    record LowStock(String sku, String name, long onHand, long reserved, long available) {
    }

    record Shortage(String sku, String name, long orders) {
    }

    /** @param shortages what customers ordered in the range and could not get */
    record InventoryReport(long skus, long unitsOnHand, long unitsReserved, List<LowStock> lowStock,
            List<Shortage> shortages) {
    }

    /** Hours are null if nothing was shipped or delivered. */
    record WarehousePerformance(UUID warehouseId, String code, String name, boolean active, int dailyCapacity,
            int openOrders, long shipped, long delivered, Double medianHoursToShip, Double slowestTenthHoursToShip,
            Double medianHoursInTransit) {
    }

    private static final int LIST_LIMIT = 100;

    private final JdbcClient jdbc;

    Reports(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A refund counts on the day it was made, so the figures of past days never change. */
    List<DailyRevenue> revenue(DateRange range) {
        return jdbc.sql("""
                select day, currency, sum(orders) as orders, sum(gross) as gross, sum(refunded) as refunded
                from (select (paid_at at time zone 'UTC')::date as day, currency, 1 as orders, paid_minor as gross,
                             0 as refunded
                        from order_facts where paid_at >= :start and paid_at < :end
                      union all
                      select (refunded_at at time zone 'UTC')::date, currency, 0, 0, refunded_minor
                        from order_facts where refunded_at >= :start and refunded_at < :end) as movements
                group by day, currency order by day, currency
                """)
                .param("start", range.start()).param("end", range.end())
                .query((row, number) -> new DailyRevenue(row.getObject("day", LocalDate.class),
                        row.getString("currency"), row.getLong("orders"), row.getLong("gross"),
                        row.getLong("refunded"), row.getLong("gross") - row.getLong("refunded")))
                .list();
    }

    @Transactional(readOnly = true)
    public OrderStatistics orders(DateRange range) {
        Map<String, Long> reasons = new LinkedHashMap<>();
        jdbc.sql("""
                select failure_reason, count(*) as orders from order_facts
                where placed_at >= :start and placed_at < :end and failure_reason is not null
                group by failure_reason order by orders desc, failure_reason
                """)
                .param("start", range.start()).param("end", range.end())
                .query(row -> {
                    reasons.put(row.getString("failure_reason"), row.getLong("orders"));
                });
        return jdbc.sql("""
                select count(*) as placed, count(paid_at) as paid, count(confirmed_at) as confirmed,
                       count(shipped_at) as shipped, count(delivered_at) as delivered,
                       count(cancelled_at) as cancelled, count(failed_at) as failed, count(refunded_at) as refunded
                from order_facts where placed_at >= :start and placed_at < :end
                """)
                .param("start", range.start()).param("end", range.end())
                .query((row, number) -> new OrderStatistics(row.getLong("placed"), row.getLong("paid"),
                        row.getLong("confirmed"), row.getLong("shipped"), row.getLong("delivered"),
                        row.getLong("cancelled"), row.getLong("failed"), row.getLong("refunded"), reasons))
                .single();
    }

    /** Products that sold best by revenue. Includes units that were refunded later, and shows how many. */
    List<ProductPerformance> products(DateRange range, int limit) {
        return jdbc.sql("""
                select l.sku, p.product_id, coalesce(p.name, max(l.product_name)) as name, o.currency,
                       sum(l.quantity) as sold, sum(l.quantity * l.unit_price_minor) as revenue,
                       coalesce(sum(l.quantity) filter (where o.refunded_at is not null), 0) as refunded
                from order_facts o join order_line_facts l on l.order_id = o.order_id
                     left join product_ref p on p.sku = l.sku
                where o.paid_at >= :start and o.paid_at < :end
                group by l.sku, p.product_id, p.name, o.currency
                order by revenue desc, l.sku limit :limit
                """)
                .param("start", range.start()).param("end", range.end()).param("limit", limit)
                .query((row, number) -> new ProductPerformance(row.getString("sku"),
                        row.getObject("product_id", UUID.class), row.getString("name"), row.getString("currency"),
                        row.getLong("sold"), row.getLong("revenue"), row.getLong("refunded")))
                .list();
    }

    /**
     * @param threshold a SKU is low if no single warehouse has more units available, because an
     *                  order is never split
     */
    @Transactional(readOnly = true)
    public InventoryReport inventory(DateRange range, int threshold) {
        List<LowStock> low = jdbc.sql("""
                select s.sku, p.name, sum(s.on_hand) as on_hand, sum(s.reserved) as reserved
                from stock_levels s left join product_ref p on p.sku = s.sku
                group by s.sku, p.name having max(s.on_hand - s.reserved) <= :threshold
                order by max(s.on_hand - s.reserved), s.sku limit :limit
                """)
                .param("threshold", threshold).param("limit", LIST_LIMIT)
                .query((row, number) -> new LowStock(row.getString("sku"), row.getString("name"),
                        row.getLong("on_hand"), row.getLong("reserved"),
                        row.getLong("on_hand") - row.getLong("reserved")))
                .list();
        List<Shortage> shortages = jdbc.sql("""
                select s.sku, p.name, count(*) as orders
                from shortages s left join product_ref p on p.sku = s.sku
                where s.occurred_at >= :start and s.occurred_at < :end
                group by s.sku, p.name order by orders desc, s.sku limit :limit
                """)
                .param("start", range.start()).param("end", range.end()).param("limit", LIST_LIMIT)
                .query((row, number) -> new Shortage(row.getString("sku"), row.getString("name"),
                        row.getLong("orders")))
                .list();
        return jdbc.sql("""
                select count(distinct sku) as skus, coalesce(sum(on_hand), 0) as on_hand,
                       coalesce(sum(reserved), 0) as reserved from stock_levels
                """)
                .query((row, number) -> new InventoryReport(row.getLong("skus"), row.getLong("on_hand"),
                        row.getLong("reserved"), low, shortages))
                .single();
    }

    /** Orders that were shipped in the range. The median says more than an average, which one lost parcel distorts. */
    List<WarehousePerformance> fulfillment(DateRange range) {
        return jdbc.sql("""
                select w.id, w.code, w.name, w.active, w.daily_capacity, w.open_orders,
                       count(o.order_id) as shipped, count(o.delivered_at) as delivered,
                       percentile_cont(0.5) within group (order by extract(epoch from o.shipped_at - o.confirmed_at))
                           / 3600 as median_to_ship,
                       percentile_cont(0.9) within group (order by extract(epoch from o.shipped_at - o.confirmed_at))
                           / 3600 as slow_to_ship,
                       percentile_cont(0.5) within group (order by extract(epoch from o.delivered_at - o.shipped_at))
                           / 3600 as median_in_transit
                from warehouse_ref w
                     left join order_facts o
                       on o.warehouse_id = w.id and o.shipped_at >= :start and o.shipped_at < :end
                group by w.id order by w.code
                """)
                .param("start", range.start()).param("end", range.end())
                .query((row, number) -> new WarehousePerformance(row.getObject("id", UUID.class),
                        row.getString("code"), row.getString("name"), row.getBoolean("active"),
                        row.getInt("daily_capacity"), row.getInt("open_orders"), row.getLong("shipped"),
                        row.getLong("delivered"), hours(row, "median_to_ship"), hours(row, "slow_to_ship"),
                        hours(row, "median_in_transit")))
                .list();
    }

    private static Double hours(ResultSet row, String column) throws SQLException {
        double value = row.getDouble(column);
        return row.wasNull() ? null : Math.round(value * 100) / 100.0;
    }
}
