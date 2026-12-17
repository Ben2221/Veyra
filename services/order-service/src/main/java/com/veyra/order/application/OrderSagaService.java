package com.veyra.order.application;

import com.veyra.order.domain.Order;
import com.veyra.order.domain.OrderSaga;
import com.veyra.order.domain.OrderSaga.RefundReason;
import com.veyra.order.domain.OrderSaga.Step;
import com.veyra.order.domain.OrderStatus;
import com.veyra.order.infrastructure.FulfillmentCommands;
import com.veyra.order.infrastructure.InventoryCommands;
import com.veyra.order.infrastructure.OrderEvents;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.order.infrastructure.OrderRepository;
import com.veyra.order.infrastructure.OrderSagaRepository;
import com.veyra.order.infrastructure.PaymentCommands;
import com.veyra.order.infrastructure.PaymentCommands.CancelReason;
import com.veyra.platform.Ids;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Correlation;
import com.veyra.platform.messaging.UnprocessableMessageException;
import com.veyra.platform.web.ApiException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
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
 * be late, repeated or overtaken by a cancellation, so each method decides by the current status
 * and step.
 */
@Service
public class OrderSagaService {

    static final int MAX_ATTEMPTS = 5;
    private static final Duration REFUND_TIMEOUT = Duration.ofHours(24);
    private static final Logger log = LoggerFactory.getLogger(OrderSagaService.class);

    private final OrderRepository orders;
    private final OrderSagaRepository sagas;
    private final OrderQueries queries;
    private final InventoryCommands inventory;
    private final PaymentCommands payments;
    private final FulfillmentCommands fulfillment;
    private final OrderEvents events;
    private final AuditLog audit;
    private final Duration replyTimeout;
    private final Duration paymentWindow;

    OrderSagaService(OrderRepository orders, OrderSagaRepository sagas, OrderQueries queries,
            InventoryCommands inventory, PaymentCommands payments, FulfillmentCommands fulfillment,
            OrderEvents events, AuditLog audit,
            @Value("${veyra.order.reply-timeout}") Duration replyTimeout,
            @Value("${veyra.order.payment-window}") Duration paymentWindow) {
        this.orders = orders;
        this.sagas = sagas;
        this.queries = queries;
        this.inventory = inventory;
        this.payments = payments;
        this.fulfillment = fulfillment;
        this.events = events;
        this.audit = audit;
        this.replyTimeout = replyTimeout;
        this.paymentWindow = paymentWindow;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void start(Order order) {
        OrderSaga saga = new OrderSaga(order.getId(), Correlation.current());
        begin(Step.RESERVING, order, saga);
        sagas.save(saga);
    }

    // --- Replies of Inventory

    @Transactional
    public void inventoryReserved(UUID orderId, UUID reservationId, UUID warehouseId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        switch (order.getStatus()) {
            case PENDING -> {
                order.transitionTo(OrderStatus.INVENTORY_RESERVED, "STOCK_HELD", eventId);
                saga.holdsReservation(reservationId, warehouseId);
                saga.expectsPaymentBefore(Instant.now().plus(paymentWindow));
                begin(Step.INITIATING_PAYMENT, order, saga);
            }
            // A command that was sent again can succeed after the first one failed. Nobody needs
            // that stock any more.
            case FAILED, CANCELLED -> {
                if (saga.getStep() != Step.RELEASING) {
                    begin(Step.RELEASING, order, saga);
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

    /** @param warehouseId can differ from the first one if the hold had expired and stock was taken again */
    @Transactional
    public void inventoryCommitted(UUID orderId, UUID reservationId, UUID warehouseId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        // Otherwise the customer has cancelled in the meantime, and the release is on its way.
        if (saga.getStep() == Step.COMMITTING) {
            saga.holdsReservation(reservationId, warehouseId);
            order.transitionTo(OrderStatus.CONFIRMED, "STOCK_COMMITTED", eventId);
            events.confirmed(order);
            begin(Step.FULFILLING, order, saga);
        }
    }

    /** The customer has paid, but the hold expired and the goods were sold to somebody else. */
    @Transactional
    public void inventoryCommitFailed(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.COMMITTING) {
            order.transitionTo(OrderStatus.REFUND_PENDING, "STOCK_UNAVAILABLE", eventId);
            refund(RefundReason.STOCK_UNAVAILABLE, order, saga);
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
            events.cancelled(order, false);
        }
        saga.finish();
    }

    // --- Replies of Payment

    @Transactional
    public void paymentInitiated(UUID orderId, UUID paymentId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        saga.hasPayment(paymentId);
        if (saga.getStep() == Step.INITIATING_PAYMENT) {
            order.transitionTo(OrderStatus.PAYMENT_PENDING, "PAYMENT_READY", eventId);
            saga.await(Step.AWAITING_PAYMENT, saga.getPayBefore());
        }
    }

    @Transactional
    public void paymentSucceeded(UUID orderId, UUID paymentId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        saga.hasPayment(paymentId);
        switch (order.getStatus()) {
            case INVENTORY_RESERVED, PAYMENT_PENDING -> {
                if (saga.getStep() == Step.COMMITTING) {
                    return;
                }
                // Also after the payment window: the customer was faster than the request to cancel.
                if (order.getStatus() == OrderStatus.INVENTORY_RESERVED) {
                    order.transitionTo(OrderStatus.PAYMENT_PENDING, "PAYMENT_READY", eventId);
                }
                begin(Step.COMMITTING, order, saga);
            }
            case CANCELLATION_PENDING -> refundCancelled(order, saga, eventId);
            // Money was taken for an order that will not be delivered. Somebody must look at it.
            case PENDING, FAILED, CANCELLED -> throw new UnprocessableMessageException(
                    "Order " + orderId + " was paid while it was " + order.getStatus());
            // A repeated reply.
            default -> { }
        }
    }

    /** No money was taken, and none can be taken later. */
    @Transactional
    public void paymentFailed(UUID orderId, String reason, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        switch (saga.getStep()) {
            case INITIATING_PAYMENT, AWAITING_PAYMENT, CLOSING_PAYMENT -> {
                if (order.getStatus() != OrderStatus.CANCELLATION_PENDING) {
                    fail(order, reason.equals("EXPIRED") ? "PAYMENT_EXPIRED" : "PAYMENT_FAILED", eventId);
                }
                begin(Step.RELEASING, order, saga);
            }
            case COMMITTING -> throw new UnprocessableMessageException(
                    "The payment of order " + orderId + " failed after it had succeeded");
            default -> { }
        }
    }

    @Transactional
    public void refundCompleted(UUID orderId, UUID refundId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.REFUNDING && refundId.equals(saga.getRefundId())) {
            order.transitionTo(OrderStatus.REFUNDED, "REFUND_COMPLETED", eventId);
            saga.finish();
        }
    }

    /** Payment has already tried repeatedly, so only an operator can help. */
    @Transactional
    public void refundFailed(UUID orderId, UUID refundId, String reason) {
        lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.REFUNDING && refundId.equals(saga.getRefundId())) {
            log.error("The refund of order {} failed and needs attention: {}", orderId, reason);
            saga.giveUp();
        }
    }

    // --- Progress and replies of Fulfillment

    @Transactional
    public void fulfillmentStarted(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        // Otherwise a repeated event, or the customer has cancelled and Fulfillment decides.
        if (order.getStatus() == OrderStatus.CONFIRMED) {
            order.transitionTo(OrderStatus.PROCESSING, "PICKING_STARTED", eventId);
        }
    }

    @Transactional
    public void shipmentCreated(UUID orderId, String carrier, String trackingNumber, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (order.getCarrier() != null) {
            return;
        }
        if (order.getStatus() != OrderStatus.SHIPPED && order.getStatus() != OrderStatus.DELIVERED) {
            ship(order, saga, eventId);
        }
        order.shippedWith(carrier, trackingNumber);
    }

    @Transactional
    public void shipmentDelivered(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        if (order.getStatus() == OrderStatus.SHIPPED) {
            order.transitionTo(OrderStatus.DELIVERED, "DELIVERY_CONFIRMED", eventId);
            saga(orderId).finish();
        } else if (order.getStatus() != OrderStatus.DELIVERED && order.getCarrier() == null) {
            throw new UnprocessableMessageException(
                    "Order " + orderId + " was delivered while it was " + order.getStatus());
        }
    }

    /** The goods have not left and never will. */
    @Transactional
    public void fulfillmentCancelled(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.CANCELLING_FULFILLMENT) {
            refundCancelled(order, saga, eventId);
        }
    }

    /** The shipment was announced earlier, unless that message failed. Then the tracking number is still missing. */
    @Transactional
    public void fulfillmentCancellationRejected(UUID orderId, UUID eventId) {
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.CANCELLING_FULFILLMENT) {
            ship(order, saga, eventId);
        }
    }

    /** Also ends a cancellation that came too late: the customer keeps the goods and pays for them. */
    private void ship(Order order, OrderSaga saga, UUID eventId) {
        boolean cancelling = saga.getStep() == Step.CANCELLING_FULFILLMENT;
        if (!cancelling && saga.getStep() != Step.FULFILLING) {
            throw new UnprocessableMessageException(
                    "Order " + order.getId() + " was shipped while it was " + order.getStatus());
        }
        if (order.getStatus() == OrderStatus.CONFIRMED) {
            order.transitionTo(OrderStatus.PROCESSING, "PICKING_STARTED", eventId);
        }
        order.transitionTo(OrderStatus.SHIPPED, cancelling ? "SHIPPED_BEFORE_CANCELLATION" : "SHIPMENT_CREATED",
                eventId);
        saga.await(Step.FULFILLING, null);
    }

    // --- Customers and operators

    /** Repeating the call changes nothing. */
    @Transactional
    public void cancel(UUID customerId, UUID orderId) {
        Order order = orders.findForUpdate(orderId).filter(found -> found.getCustomerId().equals(customerId))
                .orElseThrow(() -> ApiException.notFound("The order"));
        OrderSaga saga = saga(orderId);
        switch (order.getStatus()) {
            // Even if no reply has come yet, stock may be held, so Inventory must confirm the release.
            case PENDING -> {
                order.transitionTo(OrderStatus.CANCELLATION_PENDING, "CANCELLED_BY_CUSTOMER", null);
                begin(Step.RELEASING, order, saga);
            }
            case INVENTORY_RESERVED, PAYMENT_PENDING -> {
                boolean paid = saga.getStep() == Step.COMMITTING;
                order.transitionTo(OrderStatus.CANCELLATION_PENDING, "CANCELLED_BY_CUSTOMER", null);
                if (paid) {
                    refundCancelled(order, saga, null);
                } else {
                    // The customer may be paying in another window. The provider decides.
                    begin(Step.CLOSING_PAYMENT, order, saga);
                }
            }
            // The goods may be leaving at this moment. Fulfillment decides.
            case CONFIRMED, PROCESSING -> {
                order.transitionTo(OrderStatus.CANCELLATION_PENDING, "CANCELLED_BY_CUSTOMER", null);
                begin(Step.CANCELLING_FULFILLMENT, order, saga);
            }
            case CANCELLATION_PENDING, CANCELLED, REFUND_PENDING, REFUNDED -> { }
            default -> throw ApiException.conflict("INVALID_ORDER_STATE",
                    "An order with status " + order.getStatus() + " cannot be cancelled.");
        }
    }

    /**
     * Returns the money of a delivered order. The stock does not come back by itself.
     *
     * @return the order
     */
    @Transactional
    public UUID refundDelivered(UUID actorId, UUID paymentId) {
        UUID orderId = sagas.findOrderByPayment(paymentId).orElseThrow(() -> ApiException.notFound("The payment"));
        Order order = lock(orderId);
        OrderSaga saga = saga(orderId);
        switch (order.getStatus()) {
            case DELIVERED -> Correlation.with(saga.getCorrelationId(), () -> {
                order.transitionTo(OrderStatus.REFUND_PENDING, "REFUNDED_BY_ADMINISTRATOR", null);
                refund(RefundReason.ADMIN_REQUEST, order, saga);
                audit.record(actorId, "ORDER_REFUNDED", orderId, Map.of("paymentId", paymentId));
            });
            case REFUND_PENDING, REFUNDED -> { }
            default -> throw ApiException.conflict("INVALID_ORDER_STATE",
                    "Only a delivered order can be refunded. This one is " + order.getStatus() + ".");
        }
        return orderId;
    }

    /** Sends the command of the current step again, for example after its cause of failure was repaired. */
    @Transactional
    public void retryStep(UUID actorId, UUID orderId) {
        Order order = orders.findForUpdate(orderId).orElseThrow(() -> ApiException.notFound("The order"));
        OrderSaga saga = saga(orderId);
        if (saga.getStep() == Step.DONE || saga.getStep() == Step.AWAITING_PAYMENT) {
            throw ApiException.conflict("NOTHING_TO_RETRY", "The order is not waiting for another service.");
        }
        Correlation.with(saga.getCorrelationId(), () -> {
            begin(saga.getStep(), order, saga);
            audit.record(actorId, "ORDER_STEP_RETRIED", orderId, Map.of("step", saga.getStep()));
        });
    }

    // --- Deadlines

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
            // The order does not fail yet: the customer may have paid a moment ago.
            case AWAITING_PAYMENT -> begin(Step.CLOSING_PAYMENT, order, saga);
            // Never given up, because nobody but the provider knows whether money was taken.
            case CLOSING_PAYMENT -> {
                sendAgain(order, saga);
                if (saga.getAttempts() > MAX_ATTEMPTS) {
                    saga.callForAttention();
                }
            }
            case RESERVING, INITIATING_PAYMENT, COMMITTING, CANCELLING_FULFILLMENT, RELEASING -> {
                if (saga.getAttempts() < MAX_ATTEMPTS) {
                    sendAgain(order, saga);
                } else {
                    giveUp(order, saga);
                }
            }
            // Only an order that was confirmed before fulfillment existed has a deadline here.
            case FULFILLING -> sendAgain(order, saga);
            case REFUNDING -> giveUp(order, saga);
            case DONE -> throw new IllegalStateException("A finished saga has no deadline");
        }
    }

    private static void giveUp(Order order, OrderSaga saga) {
        saga.giveUp();
        log.error("Order {} got no reply while {} and needs attention", order.getId(), saga.getStep());
    }

    // --- Shared

    private void begin(Step step, Order order, OrderSaga saga) {
        saga.await(step, deadline(step, 1));
        send(order, saga);
    }

    /** The other service recognises the repeated command by its order or refund ID and repeats its reply. */
    private void sendAgain(Order order, OrderSaga saga) {
        saga.attemptAgain(deadline(saga.getStep(), saga.getAttempts() + 1));
        send(order, saga);
    }

    /** @return null if the step may take any time */
    private Instant deadline(Step step, int attempt) {
        Duration patience = switch (step) {
            // 2, 4, 8, 16 and then 32 minutes: Payment is itself waiting for the provider.
            case CLOSING_PAYMENT -> replyTimeout.multipliedBy(1L << Math.min(attempt, 5));
            case REFUNDING -> REFUND_TIMEOUT;
            // Picking and shipping are done by people and can take days.
            case FULFILLING -> null;
            default -> replyTimeout;
        };
        return patience == null ? null : Instant.now().plus(patience);
    }

    private void send(Order order, OrderSaga saga) {
        switch (saga.getStep()) {
            case RESERVING -> inventory.reserve(order);
            case INITIATING_PAYMENT -> payments.initiate(order, saga.getPayBefore());
            case CLOSING_PAYMENT -> payments.cancel(order, order.getStatus() == OrderStatus.CANCELLATION_PENDING
                    ? CancelReason.ORDER_CANCELLED : CancelReason.EXPIRED);
            case COMMITTING -> inventory.commit(order, saga.getReservationId());
            case FULFILLING -> fulfillment.request(order, saga.getWarehouseId());
            case CANCELLING_FULFILLMENT -> fulfillment.cancel(order);
            case RELEASING -> inventory.release(order);
            case REFUNDING -> payments.refund(order, saga.getRefundId(), saga.getRefundReason());
            case AWAITING_PAYMENT, DONE -> throw new IllegalStateException(saga.getStep() + " has no command");
        }
    }

    /**
     * The customer cancelled and has paid. The refund does not wait for Inventory: the release
     * cannot be refused, and a failure there ends in a dead letter.
     */
    private void refundCancelled(Order order, OrderSaga saga, UUID eventId) {
        order.transitionTo(OrderStatus.REFUND_PENDING, "PAYMENT_CAPTURED", eventId);
        events.cancelled(order, true);
        inventory.release(order);
        refund(RefundReason.ORDER_CANCELLED, order, saga);
    }

    private void refund(RefundReason reason, Order order, OrderSaga saga) {
        saga.owesRefund(Ids.next(), reason);
        begin(Step.REFUNDING, order, saga);
    }

    private void fail(Order order, String reason, UUID eventId) {
        order.transitionTo(OrderStatus.FAILED, reason, eventId);
        events.failed(order, reason);
    }

    private Order lock(UUID orderId) {
        return orders.findForUpdate(orderId)
                .orElseThrow(() -> new UnprocessableMessageException("There is no order " + orderId));
    }

    private OrderSaga saga(UUID orderId) {
        return sagas.findById(orderId).orElseThrow();
    }
}
