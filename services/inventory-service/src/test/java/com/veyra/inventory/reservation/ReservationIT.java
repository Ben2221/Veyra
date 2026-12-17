package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.veyra.inventory.InventoryTest;
import com.veyra.inventory.reservation.Reservation.Line;
import com.veyra.inventory.reservation.Reservation.Status;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

class ReservationIT extends InventoryTest {

    @Autowired
    ReservationService service;

    private final UUID order = UUID.randomUUID();

    @Test
    void holdsEveryLineForHalfAnHour() {
        UUID warehouse = warehouse();
        String first = stock(warehouse, newSku(), 5);
        String second = stock(warehouse, newSku(), 5);

        // The same SKU twice counts as one line with both quantities.
        Reservation held = reserve(order, new Line(first, 1), new Line(second, 2), new Line(first, 2));

        assertThat(held.status()).isEqualTo(Status.HELD);
        assertThat(held.warehouseId()).isEqualTo(warehouse);
        assertThat(held.lines()).containsExactlyInAnyOrder(new Line(first, 3), new Line(second, 2));
        assertThat(Duration.between(Instant.now(), held.expiresAt())).isBetween(
                Duration.ofMinutes(29), Duration.ofMinutes(31));
        assertStock(warehouse, first, 5, 3);
        assertStock(warehouse, second, 5, 2);
    }

    @Test
    void holdsNothingIfOneLineIsMissing() {
        UUID warehouse = warehouse();
        String plenty = stock(warehouse, newSku(), 5);
        String scarce = stock(warehouse, newSku(), 1);

        assertRejected(service.reserve(order, List.of(new Line(plenty, 1), new Line(scarce, 2))),
                ReserveResult.Reason.INSUFFICIENT_STOCK, scarce);
        assertStock(warehouse, plenty, 5, 0);
        assertStock(warehouse, scarce, 1, 0);

        assertRejected(service.reserve(order, List.of(new Line(plenty, 1), new Line("NO-SUCH-SKU", 1))),
                ReserveResult.Reason.UNKNOWN_SKU, "NO-SUCH-SKU");
    }

    @Test
    void doesNotSplitAnOrderBetweenWarehouses() {
        String first = stock(warehouse(), newSku(), 5);
        String second = stock(warehouse(), newSku(), 5);

        assertThat(service.reserve(order, List.of(new Line(first, 1), new Line(second, 1))))
                .asInstanceOf(InstanceOfAssertFactories.type(ReserveResult.Rejected.class))
                .satisfies(rejected -> assertThat(rejected.skus()).containsExactlyInAnyOrder(first, second));
    }

    @Test
    void choosesTheWarehouseWithMostCapacityThatHasTheStock() {
        String sku = newSku();
        UUID busy = warehouse(1, 100, 90);
        UUID idle = warehouse(2, 100, 10);
        UUID closed = warehouse(1, 1000, 0);
        stock(busy, sku, 5);
        stock(idle, sku, 1);
        stock(closed, sku, 5);
        jdbc.sql("update warehouses_ref set active = false where id = :id").param("id", closed).update();

        assertThat(reserve(UUID.randomUUID(), new Line(sku, 1)).warehouseId()).isEqualTo(idle);
        assertThat(reserve(UUID.randomUUID(), new Line(sku, 1)).warehouseId()).isEqualTo(busy);
    }

    @Test
    void repeatedCommandsHaveOneEffect() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);

        Reservation held = reserve(order, new Line(sku, 2));
        assertThat(reserve(order, new Line(sku, 2)).id()).isEqualTo(held.id());
        assertStock(warehouse, sku, 5, 2);

        assertThat(commit()).isEqualTo(commit());
        assertStock(warehouse, sku, 5, 2);

        service.release(order);
        service.release(order);
        assertStock(warehouse, sku, 5, 0);
    }

    @Test
    void aReleaseThatArrivesFirstBlocksTheReservation() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);

        service.release(order);

        assertThat(service.reserve(order, List.of(new Line(sku, 1)))).isEqualTo(
                new ReserveResult.Rejected(ReserveResult.Reason.ORDER_ALREADY_RELEASED, List.of()));
        assertStock(warehouse, sku, 5, 0);
    }

    @Test
    void expiryReturnsTheStockButSparesCommittedOrders() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        UUID paid = UUID.randomUUID();
        UUID recent = UUID.randomUUID();
        reserve(order, new Line(sku, 1));
        reserve(paid, new Line(sku, 1));
        reserve(recent, new Line(sku, 1));
        service.commit(paid);
        makeOverdue(order);
        makeOverdue(paid);

        expireAll();

        assertThat(status(order)).isEqualTo("EXPIRED");
        assertThat(status(paid)).isEqualTo("COMMITTED");
        assertThat(status(recent)).isEqualTo("HELD");
        assertStock(warehouse, sku, 5, 2);
        // The stock was already returned, so a release must not return it twice.
        service.release(order);
        assertStock(warehouse, sku, 5, 2);
    }

    @Test
    void aLatePaymentTakesTheStockAgainFromAnyWarehouse() {
        String sku = newSku();
        UUID first = warehouse(1, 100, 0);
        UUID second = warehouse(2, 100, 0);
        stock(first, sku, 1);
        stock(second, sku, 1);
        assertThat(reserve(order, new Line(sku, 1)).warehouseId()).isEqualTo(first);
        makeOverdue(order);
        expireAll();
        reserve(UUID.randomUUID(), new Line(sku, 1));

        assertThat(commit()).asInstanceOf(InstanceOfAssertFactories.type(CommitResult.Committed.class))
                .satisfies(result -> assertThat(result.reservation().warehouseId()).isEqualTo(second));
        assertStock(first, sku, 1, 1);
        assertStock(second, sku, 1, 1);
    }

    @Test
    void aLatePaymentFailsIfTheStockIsGone() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 1);
        reserve(order, new Line(sku, 1));
        makeOverdue(order);
        expireAll();
        reserve(UUID.randomUUID(), new Line(sku, 1));

        assertThat(commit()).isEqualTo(new CommitResult.Failed(List.of(sku)));
        assertStock(warehouse, sku, 1, 1);
    }

    @Test
    void shippingRemovesTheStockOnce() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        reserve(order, new Line(sku, 2));
        assertThatThrownBy(() -> service.fulfil(order)).isInstanceOf(IllegalStateException.class);
        commit();

        service.fulfil(order);
        service.fulfil(order);

        assertStock(warehouse, sku, 3, 0);
        assertThatThrownBy(() -> service.release(order)).isInstanceOf(IllegalStateException.class);
        assertStock(warehouse, sku, 3, 0);
    }

    @Test
    void theDatabaseItselfRefusesOverselling() {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 1);
        assertThatThrownBy(() -> jdbc.sql("update stock_items set reserved = 2 where sku = :sku")
                .param("sku", sku).update())
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("stock_items_not_oversold");
    }

    private Reservation reserve(UUID orderId, Line... lines) {
        return ((ReserveResult.Reserved) service.reserve(orderId, List.of(lines))).reservation();
    }

    private CommitResult commit() {
        return service.commit(order);
    }

    private void makeOverdue(UUID orderId) {
        jdbc.sql("update reservations set expires_at = now() - interval '1 second' where order_id = :order")
                .param("order", orderId).update();
    }

    private void expireAll() {
        while (service.expireNext()) {
            // Each call expires one.
        }
    }

    private String status(UUID orderId) {
        return jdbc.sql("select status from reservations where order_id = :order").param("order", orderId)
                .query(String.class).single();
    }

    private static void assertRejected(ReserveResult result, ReserveResult.Reason reason, String sku) {
        assertThat(result).isEqualTo(new ReserveResult.Rejected(reason, List.of(sku)));
    }
}
