package com.veyra.order.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderTest {

    private final Order order = order(new Order.Item("A", "Mug", "Black", 1800, 2),
            new Order.Item("B", "Bottle", "500 ml", 2900, 1));

    @Test
    void addsUpItsLines() {
        assertThat(order.getTotal()).isEqualTo(new Money(6500, "USD"));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
    }

    @Test
    void recordsEveryChange() {
        order.transitionTo(OrderStatus.INVENTORY_RESERVED, "STOCK_HELD", UUID.randomUUID());
        order.transitionTo(OrderStatus.FAILED, "PAYMENT_EXPIRED", null);

        assertThat(order.getHistory()).extracting(OrderStatusChange::getToStatus)
                .containsExactly(OrderStatus.PENDING, OrderStatus.INVENTORY_RESERVED, OrderStatus.FAILED);
    }

    @Test
    void refusesAnUndocumentedChange() {
        assertThatThrownBy(() -> order.transitionTo(OrderStatus.SHIPPED, "TEST", null))
                .isInstanceOf(IllegalStateException.class);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getHistory()).hasSize(1);
    }

    @Test
    void refusesATotalThatDoesNotFit() {
        assertThatThrownBy(() -> order(new Order.Item("A", "Mug", "Black", Long.MAX_VALUE, 2)))
                .isInstanceOf(ArithmeticException.class);
    }

    private static Order order(Order.Item... items) {
        return new Order(UUID.randomUUID(), "VYR-1", UUID.randomUUID(), UUID.randomUUID(), "customer@example.com",
                new Address("Sample Customer", "1 Example Street", null, "Springfield", null, "12345", "US"), "USD",
                List.of(items));
    }
}
