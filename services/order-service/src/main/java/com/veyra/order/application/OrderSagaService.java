package com.veyra.order.application;

import com.veyra.order.domain.Order;
import com.veyra.order.domain.OrderSaga;
import com.veyra.order.domain.OrderSaga.Step;
import com.veyra.order.domain.OrderStatus;
import com.veyra.order.infrastructure.InventoryCommands;
import com.veyra.order.infrastructure.OrderEvents;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.order.infrastructure.OrderRepository;
import com.veyra.order.infrastructure.OrderSagaRepository;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.messaging.UnprocessableMessageException;
import com.veyra.platform.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Directs an order through the other services, as described in docs/saga-pattern.md.
 *
 * <p>Every method locks the order first. Messages, customers and deadlines that concern the same
 * order therefore act one after another, and each sees the result of the one before. Replies can
 * be late, repeated or overtaken by a cancellation, so each method decides by the current status.
 *
 * <p>Payment does not exist yet. An order whose stock is reserved waits for the payment window
 * and then fails, which returns the stock.
 */
@Service
public class OrderSagaService {

    static final int MAX_ATTEMPTS = 5;
    private static final Logger log = LoggerFactory.getLogger(OrderSagaService.class);

    private final OrderRepository orders;
    private final OrderSagaRepository sagas;
    private final OrderQueries queries;
    private final InventoryCommands inventory;
    private final OrderEvents events;
    private final Duration replyTimeout;
    private final Duration paymentWindow;

    OrderSagaService(OrderRepository orders, OrderSagaRepository sagas, OrderQueries queries,
            InventoryCommands inventory, OrderEvents events,
            @Value("${veyra.order.reply-timeout}") Duration replyTimeout,
            @Value("${veyra.order.payment-window}") Duration paymentWindow) {
        this.orders = orders;
        this.sagas = sagas;
        this.queries = queries;
        this.inventory = inventory;
        this.events = events;
        this.replyTimeout = replyTimeout;
        this.paymentWindow = paymentWindow;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void start(Order order) {
        sagas.save(new OrderSaga(order.getId(), Correlation.current(), replyDeadline()));
        inventory.reserve(order);
    }

    @Transactional
    public void inventoryReserved(UUID orderId, UUID reservationId, UUID warehouseId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        switch (order.getStatus()) {
            case PENDING -> {
                order.transitionTo(OrderStatus.INVENTORY_RESERVED, "STOCK_HELD", eventId);
                saga.holdsReservation(reservationId, warehouseId);
                saga.await(Step.AWAITING_PAYMENT, Instant.now().plus(paymentWindow));
            }
            // A command that was sent again can succeed after the first one failed. Nobody needs
            // that stock any more.
            case FAILED, CANCELLED -> {
                if (saga.getStep() != Step.RELEASING) {
                    release(order, saga);
                }
            }
            // Either a repeated reply, or the stock is already being returned.
            default -> { }
        }
    }

    @Transactional
    public void inventoryReservationFailed(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        if (order.getStatus() == OrderStatus.PENDING) {
            fail(order, "INVENTORY_UNAVAILABLE", eventId);
            saga(orderId).finish();
        }
    }

    /** The reply to a release. Not for reservations that merely expired. */
    @Transactional
    public void inventoryReleased(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() != Step.RELEASING) {
            return;
        }
        if (order.getStatus() == OrderStatus.CANCELLATION_PENDING) {
            order.transitionTo(OrderStatus.CANCELLED, "STOCK_RELEASED", eventId);
            events.cancelled(order);
        }
        saga.finish();
    }

    /** Repeating the call changes nothing. */
    @Transactional
    public void cancel(UUID customerId, UUID orderId) {
        Order order = orders.findForUpdate(orderId).filter(found -> found.getCustomerId().equals(customerId))
                .orElseThrow(() -> ApiException.notFound("The order"));
        switch (order.getStatus()) {
            // Even if no reply has come yet, stock may be held, so Inventory must confirm the release.
            case PENDING, INVENTORY_RESERVED -> {
                order.transitionTo(OrderStatus.CANCELLATION_PENDING, "CANCELLED_BY_CUSTOMER", null);
                release(order, saga(orderId));
            }
            case CANCELLATION_PENDING, CANCELLED -> { }
            default -> throw ApiException.conflict("INVALID_ORDER_STATE",
                    "An order with status " + order.getStatus() + " cannot be cancelled.");
        }
    }

    /**
     * Acts on one saga that has waited too long. Safe to run on several instances.
     *
     * @return whether there was one
     */
    @Transactional
    public boolean advanceNextOverdue() {
        Instant now = Instant.now();
        Optional<UUID> orderId = queries.lockNextOverdue(now);
        orderId.ifPresent(id -> {
            OrderSaga saga = saga(id);
            // A reply may have arrived between finding the order and locking it.
            if (saga.isOverdue(now)) {
                Correlation.with(saga.getCorrelationId(), () -> advance(lock(id), saga));
            }
        });
        return orderId.isPresent();
    }

    private void advance(Order order, OrderSaga saga) {
        switch (saga.getStep()) {
            case RESERVING -> retry(saga, order, () -> inventory.reserve(order));
            case RELEASING -> retry(saga, order, () -> inventory.release(order));
            case AWAITING_PAYMENT -> {
                fail(order, "PAYMENT_EXPIRED", null);
                release(order, saga);
            }
            case DONE -> throw new IllegalStateException("A finished saga has no deadline");
        }
    }

    /** The other service recognises the repeated command by its order ID and repeats its reply. */
    private void retry(OrderSaga saga, Order order, Runnable command) {
        if (saga.getAttempts() >= MAX_ATTEMPTS) {
            saga.giveUp();
            log.error("Order {} got no reply while {} and needs attention", order.getId(), saga.getStep());
            return;
        }
        saga.attemptAgain(replyDeadline());
        command.run();
    }

    private void release(Order order, OrderSaga saga) {
        saga.await(Step.RELEASING, replyDeadline());
        inventory.release(order);
    }

    private void fail(Order order, String reason, UUID eventId) {
        order.transitionTo(OrderStatus.FAILED, reason, eventId);
        events.failed(order, reason);
    }

    private Instant replyDeadline() {
        return Instant.now().plus(replyTimeout);
    }

    private Order lock(UUID orderId) {
        return orders.findForUpdate(orderId)
                .orElseThrow(() -> new UnprocessableMessageException("There is no order " + orderId));
    }

    private OrderSaga saga(UUID orderId) {
        return sagas.findById(orderId).orElseThrow();
    }
}
