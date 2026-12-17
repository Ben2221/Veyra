package com.veyra.order.application;

import com.veyra.order.domain.Address;
import com.veyra.order.domain.Money;
import com.veyra.order.domain.Order;
import com.veyra.order.domain.OrderSaga;
import com.veyra.order.domain.OrderStatus;
import com.veyra.order.infrastructure.OrderRepository;
import com.veyra.order.infrastructure.OrderSagaRepository;
import com.veyra.platform.web.ApiException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrderViews {

    public record Line(String sku, String productName, String variantName, int quantity, Money unitPrice,
            Money lineTotal) {
    }

    public record Change(OrderStatus status, String reason, Instant occurredAt) {
    }

    public record Shipment(String carrier, String trackingNumber) {
    }

    /** @param shipment null until the order has shipped */
    public record Detail(UUID id, String orderNumber, OrderStatus status, Money total, List<Line> lines,
            String contactEmail, Address shippingAddress, Shipment shipment, List<Change> history, Instant createdAt) {
    }

    /**
     * @param needsAttention true if the process needs an operator
     * @param refundId       null, like {@code paymentId}, until there is one
     */
    public record AdminDetail(UUID customerId, OrderSaga.Step sagaStep, boolean needsAttention, UUID paymentId,
            UUID refundId, Detail order) {
    }

    private final OrderRepository orders;
    private final OrderSagaRepository sagas;

    OrderViews(OrderRepository orders, OrderSagaRepository sagas) {
        this.orders = orders;
        this.sagas = sagas;
    }

    @Transactional(readOnly = true)
    public Detail forCustomer(UUID customerId, UUID orderId) {
        return orders.findById(orderId).filter(order -> order.getCustomerId().equals(customerId))
                .map(OrderViews::describe)
                .orElseThrow(() -> ApiException.notFound("The order"));
    }

    @Transactional(readOnly = true)
    public AdminDetail forAdministrator(UUID orderId) {
        Order order = orders.findById(orderId).orElseThrow(() -> ApiException.notFound("The order"));
        OrderSaga saga = sagas.findById(orderId).orElseThrow();
        return new AdminDetail(order.getCustomerId(), saga.getStep(), saga.needsAttention(),
                saga.getPaymentId(), saga.getRefundId(), describe(order));
    }

    private static Detail describe(Order order) {
        String currency = order.getTotal().currency();
        List<Line> lines = order.getLines().stream()
                .map(line -> new Line(line.getSku(), line.getProductName(), line.getVariantName(), line.getQuantity(),
                        line.getUnitPrice(),
                        new Money(line.getUnitPrice().amountMinor() * line.getQuantity(), currency)))
                .toList();
        List<Change> history = order.getHistory().stream()
                .map(change -> new Change(change.getToStatus(), change.getReason(), change.getOccurredAt()))
                .toList();
        Shipment shipment = order.getCarrier() == null ? null
                : new Shipment(order.getCarrier(), order.getTrackingNumber());
        return new Detail(order.getId(), order.getOrderNumber(), order.getStatus(), order.getTotal(), lines,
                order.getContactEmail(), order.getShippingAddress(), shipment, history, order.getCreatedAt());
    }
}
