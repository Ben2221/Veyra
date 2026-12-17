package com.veyra.order.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Only the status and the shipment change; everything else is fixed when the order is placed. */
// "Order" is a reserved word in queries, so the entity has another name there.
@Entity(name = "CustomerOrder")
@Table(name = "orders")
public class Order {

    /** One product at the price the customer agreed to. */
    public record Item(String sku, String productName, String variantName, long unitPriceMinor, int quantity) {
    }

    @Id
    private UUID id;
    @Column(updatable = false)
    private String orderNumber;
    @Column(updatable = false)
    private UUID customerId;
    @Column(updatable = false)
    private UUID cartId;
    @Column(updatable = false)
    private String contactEmail;
    @Embedded
    private Address shippingAddress;
    @Enumerated(EnumType.STRING)
    private OrderStatus status;
    @Column(updatable = false)
    private long totalMinor;
    @Column(updatable = false)
    private String currency;
    private String carrier;
    private String trackingNumber;
    @Column(updatable = false)
    private Instant createdAt;
    private Instant updatedAt;
    @Version
    private Long version;

    @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST)
    @OrderBy("position")
    private List<OrderLine> lines = new ArrayList<>();

    @OneToMany(mappedBy = "order", cascade = CascadeType.PERSIST)
    @OrderBy("occurredAt, id")
    private List<OrderStatusChange> history = new ArrayList<>();

    protected Order() {
    }

    public Order(UUID id, String orderNumber, UUID customerId, UUID cartId, String contactEmail,
            Address shippingAddress, String currency, List<Item> items) {
        if (items.isEmpty()) {
            throw new IllegalArgumentException("An order needs at least one item");
        }
        this.id = id;
        this.orderNumber = orderNumber;
        this.customerId = customerId;
        this.cartId = cartId;
        this.contactEmail = contactEmail;
        this.shippingAddress = shippingAddress;
        this.currency = currency;
        this.totalMinor = total(items);
        this.createdAt = Instant.now();
        for (Item item : items) {
            lines.add(new OrderLine(this, lines.size(), item));
        }
        enter(OrderStatus.PENDING, "ORDER_PLACED", null);
    }

    public static long total(List<Item> items) {
        long total = 0;
        for (Item item : items) {
            total = Math.addExact(total, Math.multiplyExact(item.unitPriceMinor(), item.quantity()));
        }
        return total;
    }

    /** @param causedBy the message behind the change; null for an API request or a deadline */
    public void transitionTo(OrderStatus next, String reason, UUID causedBy) {
        if (!status.canBecome(next)) {
            throw new IllegalStateException("Order " + id + " cannot change from " + status + " to " + next);
        }
        enter(next, reason, causedBy);
    }

    public void shippedWith(String newCarrier, String newTrackingNumber) {
        this.carrier = newCarrier;
        this.trackingNumber = newTrackingNumber;
    }

    private void enter(OrderStatus next, String reason, UUID causedBy) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        // Two changes in one transaction can be faster than the clock, but the history is sorted by time.
        if (updatedAt != null && !now.isAfter(updatedAt)) {
            now = updatedAt.plus(1, ChronoUnit.MICROS);
        }
        history.add(new OrderStatusChange(this, status, next, reason, causedBy, now));
        this.status = next;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getOrderNumber() {
        return orderNumber;
    }

    public UUID getCustomerId() {
        return customerId;
    }

    public UUID getCartId() {
        return cartId;
    }

    public String getContactEmail() {
        return contactEmail;
    }

    public Address getShippingAddress() {
        return shippingAddress;
    }

    public OrderStatus getStatus() {
        return status;
    }

    public Money getTotal() {
        return new Money(totalMinor, currency);
    }

    /** @return null until the order has shipped, like {@link #getTrackingNumber} */
    public String getCarrier() {
        return carrier;
    }

    public String getTrackingNumber() {
        return trackingNumber;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public List<OrderLine> getLines() {
        return List.copyOf(lines);
    }

    public List<OrderStatusChange> getHistory() {
        return List.copyOf(history);
    }
}
