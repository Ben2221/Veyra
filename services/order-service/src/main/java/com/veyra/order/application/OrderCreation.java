package com.veyra.order.application;

import com.veyra.order.domain.Order;
import com.veyra.order.infrastructure.IdempotencyKeys;
import com.veyra.order.infrastructure.OrderEvents;
import com.veyra.order.infrastructure.OrderQueries;
import com.veyra.order.infrastructure.OrderRepository;
import com.veyra.platform.Ids;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The one transaction that places an order: key, order, saga and messages, or none of them. */
@Service
class OrderCreation {

    private final IdempotencyKeys keys;
    private final OrderRepository orders;
    private final OrderQueries queries;
    private final OrderEvents events;
    private final OrderSagaService saga;

    OrderCreation(IdempotencyKeys keys, OrderRepository orders, OrderQueries queries, OrderEvents events,
            OrderSagaService saga) {
        this.keys = keys;
        this.orders = orders;
        this.queries = queries;
        this.events = events;
        this.saga = saga;
    }

    /**
     * Of several simultaneous requests with one key, the first claims it. The others wait here
     * until it has committed and then return its order.
     */
    @Transactional
    UUID create(UUID customerId, UUID key, String requestHash, UUID cartId, List<Order.Item> items,
            CheckoutRequest request) {
        UUID id = Ids.next();
        if (!keys.claim(customerId, key, requestHash, id)) {
            return keys.find(customerId, key).orElseThrow().orderFor(requestHash);
        }
        Order order = orders.save(new Order(id, queries.nextOrderNumber(), customerId, cartId, request.contactEmail(),
                request.shippingAddress(), request.expectedTotal().currency(), items));
        events.created(order);
        saga.start(order);
        return id;
    }
}
