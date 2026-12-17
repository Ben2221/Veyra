package com.veyra.inventory.reservation;

import com.veyra.inventory.reservation.Reservation.Line;
import com.veyra.inventory.reservation.Reservation.Status;
import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Correlation;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Expiry compares with the database clock only, so that clocks of several instances do not matter. */
@Repository
class ReservationRepository {

    private final JdbcClient jdbc;

    ReservationRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Locks the row until the transaction ends. */
    Optional<Reservation> findForUpdate(UUID orderId) {
        return jdbc.sql("select * from reservations where order_id = :orderId for update")
                .param("orderId", orderId).query(this::withoutLines).optional().map(this::withLines);
    }

    /** Locks one overdue hold, passing over those that another transaction is working on. */
    Optional<Reservation> findOverdueForUpdate() {
        return jdbc.sql("""
                select * from reservations where status = 'HELD' and expires_at <= now()
                order by expires_at limit 1 for update skip locked
                """)
                .query(this::withoutLines).optional().map(this::withLines);
    }

    Reservation insertHeld(UUID id, UUID orderId, UUID warehouseId, List<Line> lines, Duration lifetime) {
        UUID correlationId = Correlation.current();
        OffsetDateTime expiresAt = jdbc.sql("""
                insert into reservations (id, order_id, warehouse_id, status, expires_at, correlation_id)
                values (:id, :orderId, :warehouseId, 'HELD', now() + make_interval(secs => :seconds), :correlationId)
                returning expires_at
                """)
                .param("id", id).param("orderId", orderId).param("warehouseId", warehouseId)
                .param("seconds", (double) lifetime.toSeconds()).param("correlationId", correlationId)
                .query(OffsetDateTime.class).single();
        for (Line line : lines) {
            jdbc.sql("insert into reservation_lines (reservation_id, sku, quantity) values (:id, :sku, :quantity)")
                    .param("id", id).param("sku", line.sku()).param("quantity", line.quantity()).update();
        }
        return new Reservation(id, orderId, warehouseId, Status.HELD, expiresAt.toInstant(), correlationId,
                lines);
    }

    /** Remembers that the order must never be reserved. */
    void insertReleased(UUID orderId) {
        jdbc.sql("insert into reservations (id, order_id, status) values (:id, :orderId, 'RELEASED')")
                .param("id", Ids.next()).param("orderId", orderId).update();
    }

    void update(UUID id, Status status, UUID warehouseId) {
        jdbc.sql("""
                update reservations set status = :status, warehouse_id = :warehouseId, updated_at = now()
                where id = :id
                """)
                .param("id", id).param("status", status.name()).param("warehouseId", warehouseId).update();
    }

    /** Active warehouses that can fill every line. Takes no locks, so the answer may be outdated at once. */
    List<AllocationStrategy.Candidate> findCandidates(List<Line> lines) {
        return jdbc.sql("""
                select w.id, w.priority, w.daily_capacity, w.open_orders
                from warehouses_ref w
                where w.active and not exists (
                    select 1
                    from unnest(cast(:skus as text[]), cast(:quantities as integer[])) as line (sku, quantity)
                    where not exists (
                        select 1 from stock_items s
                        where s.warehouse_id = w.id and s.sku = line.sku
                          and s.on_hand - s.reserved >= line.quantity))
                """)
                .param("skus", skus(lines))
                .param("quantities", quantities(lines))
                .query((row, number) -> new AllocationStrategy.Candidate(row.getObject("id", UUID.class),
                        row.getInt("priority"), row.getInt("daily_capacity"), row.getInt("open_orders")))
                .list();
    }

    List<String> findUnknownSkus(List<Line> lines) {
        return jdbc.sql("""
                select line.sku from unnest(cast(:skus as text[])) as line (sku)
                where not exists (select 1 from stock_items s where s.sku = line.sku)
                order by line.sku
                """)
                .param("skus", skus(lines)).query(String.class).list();
    }

    /** SKUs that no single active warehouse has in the requested quantity. */
    List<String> findUnavailableSkus(List<Line> lines) {
        return jdbc.sql("""
                select line.sku
                from unnest(cast(:skus as text[]), cast(:quantities as integer[])) as line (sku, quantity)
                where not exists (
                    select 1 from stock_items s join warehouses_ref w on w.id = s.warehouse_id and w.active
                    where s.sku = line.sku and s.on_hand - s.reserved >= line.quantity)
                order by line.sku
                """)
                .param("skus", skus(lines)).param("quantities", quantities(lines)).query(String.class).list();
    }

    private static String[] skus(List<Line> lines) {
        return lines.stream().map(Line::sku).toArray(String[]::new);
    }

    private static Integer[] quantities(List<Line> lines) {
        return lines.stream().map(Line::quantity).toArray(Integer[]::new);
    }

    private Reservation withoutLines(ResultSet row, int number) throws SQLException {
        OffsetDateTime expiresAt = row.getObject("expires_at", OffsetDateTime.class);
        return new Reservation(row.getObject("id", UUID.class), row.getObject("order_id", UUID.class),
                row.getObject("warehouse_id", UUID.class), Status.valueOf(row.getString("status")),
                expiresAt == null ? null : expiresAt.toInstant(), row.getObject("correlation_id", UUID.class),
                List.of());
    }

    private Reservation withLines(Reservation reservation) {
        // The C collation sorts like String.compareTo, so every path locks stock rows in the same order.
        List<Line> lines = jdbc.sql("""
                select sku, quantity from reservation_lines where reservation_id = :id order by sku collate "C"
                """)
                .param("id", reservation.id())
                .query((row, number) -> new Line(row.getString("sku"), row.getInt("quantity"))).list();
        return new Reservation(reservation.id(), reservation.orderId(), reservation.warehouseId(),
                reservation.status(), reservation.expiresAt(), reservation.correlationId(), lines);
    }
}
