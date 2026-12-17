package com.veyra.inventory.reservation;

import com.veyra.inventory.TransactionLock;
import com.veyra.inventory.reservation.Reservation.Line;
import com.veyra.inventory.reservation.Reservation.Status;
import com.veyra.inventory.stock.Movement;
import com.veyra.inventory.stock.StockLedger;
import com.veyra.platform.Ids;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.messaging.UnprocessableMessageException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The reservation state machine of docs/inventory-concurrency.md. Every operation may be
 * repeated with the same order ID without a further effect.
 *
 * <p>Locks are always taken in the same order, so that no two transactions wait for each other:
 * the order ID, the reservation, then stock rows by SKU at a single warehouse.
 */
@Service
public class ReservationService {

    private final ReservationRepository reservations;
    private final StockLedger ledger;
    private final AllocationStrategy strategy;
    private final TransactionLock locks;
    private final ReservationEvents events;
    private final TransactionTemplate savepoint;
    private final Duration lifetime;

    ReservationService(ReservationRepository reservations, StockLedger ledger, AllocationStrategy strategy,
            TransactionLock locks, ReservationEvents events, PlatformTransactionManager transactions,
            @Value("${veyra.inventory.reservation-lifetime}") Duration lifetime) {
        this.reservations = reservations;
        this.ledger = ledger;
        this.strategy = strategy;
        this.locks = locks;
        this.events = events;
        this.savepoint = new TransactionTemplate(transactions);
        this.savepoint.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        this.lifetime = lifetime;
    }

    /** Holds stock for every line at one warehouse, or nothing at all. */
    @Transactional
    public ReserveResult reserve(UUID orderId, List<Line> requested) {
        locks.acquire(orderId);
        Optional<Reservation> existing = reservations.findForUpdate(orderId);
        if (existing.isPresent()) {
            return existing.get().status() == Status.RELEASED
                    ? new ReserveResult.Rejected(ReserveResult.Reason.ORDER_ALREADY_RELEASED, List.of())
                    : new ReserveResult.Reserved(existing.get());
        }

        List<Line> lines = mergeAndSort(requested);
        UUID id = Ids.next();
        Optional<UUID> warehouse = allocate(id, lines);
        if (warehouse.isPresent()) {
            return new ReserveResult.Reserved(
                    reservations.insertHeld(id, orderId, warehouse.get(), lines, lifetime));
        }
        List<String> unknown = reservations.findUnknownSkus(lines);
        return unknown.isEmpty()
                ? new ReserveResult.Rejected(ReserveResult.Reason.INSUFFICIENT_STOCK, unavailable(lines))
                : new ReserveResult.Rejected(ReserveResult.Reason.UNKNOWN_SKU, unknown);
    }

    /**
     * Makes a hold permanent after payment. If it has expired, tries to take the stock again,
     * possibly at another warehouse.
     */
    @Transactional
    public CommitResult commit(UUID orderId) {
        Reservation reservation = load(orderId);
        return switch (reservation.status()) {
            case COMMITTED, FULFILLED -> new CommitResult.Committed(reservation);
            case HELD -> commitAt(reservation, reservation.warehouseId());
            case EXPIRED -> allocate(reservation.id(), reservation.lines())
                    .map(warehouse -> commitAt(reservation, warehouse))
                    .orElseGet(() -> new CommitResult.Failed(unavailable(reservation.lines())));
            case RELEASED -> new CommitResult.Failed(reservation.lines().stream().map(Line::sku).toList());
        };
    }

    /**
     * Returns the stock. An order that was never reserved is remembered, so that a late reserve is refused.
     *
     * @return the ID of the reservation, or empty if there never was one
     */
    @Transactional
    public Optional<UUID> release(UUID orderId) {
        locks.acquire(orderId);
        Optional<Reservation> existing = reservations.findForUpdate(orderId);
        if (existing.isEmpty()) {
            reservations.insertReleased(orderId);
            return Optional.empty();
        }
        Reservation reservation = existing.get();
        switch (reservation.status()) {
            case HELD, COMMITTED -> giveBack(reservation, Status.RELEASED, Movement.Type.RELEASED);
            // Its stock was given back when it expired.
            case EXPIRED -> reservations.update(reservation.id(), Status.RELEASED, reservation.warehouseId());
            case RELEASED -> { }
            case FULFILLED -> throw new UnprocessableMessageException(
                    "Order " + orderId + " has already left the warehouse");
        }
        return reservation.warehouseId() == null ? Optional.empty() : Optional.of(reservation.id());
    }

    /** The goods left the warehouse: they are no longer on hand, and no longer reserved. */
    @Transactional
    public void fulfil(UUID orderId) {
        Reservation reservation = load(orderId);
        if (reservation.status() == Status.FULFILLED) {
            return;
        }
        if (reservation.status() != Status.COMMITTED) {
            throw new UnprocessableMessageException("Order " + orderId + " cannot ship while " + reservation.status());
        }
        for (Line line : reservation.lines()) {
            change(reservation, line, -line.quantity(), Movement.Type.FULFILLED);
        }
        reservations.update(reservation.id(), Status.FULFILLED, reservation.warehouseId());
    }

    /**
     * Gives back the stock of one overdue hold. Safe to run on several instances.
     *
     * @return whether there was one
     */
    @Transactional
    public boolean expireNext() {
        Optional<Reservation> overdue = reservations.findOverdueForUpdate();
        overdue.ifPresent(reservation -> Correlation.with(reservation.correlationId(), () -> {
            giveBack(reservation, Status.EXPIRED, Movement.Type.EXPIRED);
            events.released(reservation.orderId(), reservation.id(), "EXPIRED");
        }));
        return overdue.isPresent();
    }

    /** Tries the warehouses in order of preference, because another order may have emptied the first. */
    private Optional<UUID> allocate(UUID reservationId, List<Line> lines) {
        for (AllocationStrategy.Candidate candidate : strategy.rank(reservations.findCandidates(lines))) {
            // Rolling back to the savepoint returns the lines already held there and their locks.
            Boolean held = savepoint.execute(status -> {
                if (holdAll(reservationId, candidate.warehouseId(), lines)) {
                    return true;
                }
                status.setRollbackOnly();
                return false;
            });
            if (Boolean.TRUE.equals(held)) {
                return Optional.of(candidate.warehouseId());
            }
        }
        return Optional.empty();
    }

    private boolean holdAll(UUID reservationId, UUID warehouseId, List<Line> lines) {
        Movement movement = Movement.bySystem(Movement.Type.RESERVED, reservationId);
        return lines.stream().allMatch(line ->
                ledger.change(warehouseId, line.sku(), 0, line.quantity(), movement).isPresent());
    }

    private CommitResult commitAt(Reservation reservation, UUID warehouseId) {
        reservations.update(reservation.id(), Status.COMMITTED, warehouseId);
        return new CommitResult.Committed(reservation.committedAt(warehouseId));
    }

    private void giveBack(Reservation reservation, Status status, Movement.Type type) {
        for (Line line : reservation.lines()) {
            change(reservation, line, 0, type);
        }
        reservations.update(reservation.id(), status, reservation.warehouseId());
    }

    private void change(Reservation reservation, Line line, int onHandDelta, Movement.Type type) {
        ledger.change(reservation.warehouseId(), line.sku(), onHandDelta, -line.quantity(),
                        Movement.bySystem(type, reservation.id()))
                .orElseThrow(() -> new IllegalStateException(
                        "Stock of " + line.sku() + " does not match reservation " + reservation.id()));
    }

    private Reservation load(UUID orderId) {
        locks.acquire(orderId);
        return reservations.findForUpdate(orderId)
                .orElseThrow(() -> new UnprocessableMessageException("Order " + orderId + " has no reservation"));
    }

    /** Every SKU may be available, but not at the same warehouse. Then all of them are reported. */
    private List<String> unavailable(List<Line> lines) {
        List<String> skus = reservations.findUnavailableSkus(lines);
        return skus.isEmpty() ? lines.stream().map(Line::sku).toList() : skus;
    }

    private static List<Line> mergeAndSort(List<Line> requested) {
        if (requested.isEmpty()) {
            throw new IllegalArgumentException("An order needs at least one line");
        }
        Map<String, Integer> quantities = new TreeMap<>();
        requested.forEach(line -> quantities.merge(line.sku(), line.quantity(), Math::addExact));
        return quantities.entrySet().stream().map(entry -> new Line(entry.getKey(), entry.getValue())).toList();
    }
}
