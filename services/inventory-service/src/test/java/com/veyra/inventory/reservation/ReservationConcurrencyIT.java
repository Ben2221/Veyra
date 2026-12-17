package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.veyra.inventory.InventoryTest;
import com.veyra.inventory.reservation.Reservation.Line;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs against real PostgreSQL with 40 connections, so up to 40 transactions compete at once
 * while the other threads wait for a connection.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES)
class ReservationConcurrencyIT extends InventoryTest {

    @Autowired
    ReservationService service;

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void hundredBuyersForTenUnits() throws Exception {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 10);

        List<ReserveResult> results = inParallel(IntStream.range(0, 100)
                .<Callable<ReserveResult>>mapToObj(buyer ->
                        () -> service.reserve(UUID.randomUUID(), List.of(new Line(sku, 1))))
                .toList());

        assertThat(results).filteredOn(ReserveResult.Reserved.class::isInstance).hasSize(10);
        assertThat(results).filteredOn(result -> !(result instanceof ReserveResult.Reserved)).hasSize(90)
                .containsOnly(new ReserveResult.Rejected(ReserveResult.Reason.INSUFFICIENT_STOCK, List.of(sku)));
        assertStock(warehouse, sku, 10, 10);
        assertThat(jdbc.sql("select count(*) from reservation_lines where sku = :sku").param("sku", sku)
                .query(Integer.class).single()).isEqualTo(10);
    }

    @Test
    void hundredBuyersAcrossTwoWarehousesGetEveryUnit() throws Exception {
        String sku = newSku();
        UUID first = warehouse(1, 100, 0);
        UUID second = warehouse(2, 100, 0);
        stock(first, sku, 6);
        stock(second, sku, 4);

        List<ReserveResult> results = inParallel(IntStream.range(0, 100)
                .<Callable<ReserveResult>>mapToObj(buyer ->
                        () -> service.reserve(UUID.randomUUID(), List.of(new Line(sku, 1))))
                .toList());

        // A buyer who loses the race at the first warehouse falls back to the second.
        assertThat(results).filteredOn(ReserveResult.Reserved.class::isInstance).hasSize(10);
        assertStock(first, sku, 6, 6);
        assertStock(second, sku, 4, 4);
    }

    @Test
    void oneOrderSubmittedManyTimesIsReservedOnce() throws Exception {
        UUID warehouse = warehouse();
        // A single unit: a duplicate that tried to reserve for itself would be refused.
        String sku = stock(warehouse, newSku(), 1);
        UUID order = UUID.randomUUID();

        List<ReserveResult> results = inParallel(IntStream.range(0, 50)
                .<Callable<ReserveResult>>mapToObj(attempt ->
                        () -> service.reserve(order, List.of(new Line(sku, 1))))
                .toList());

        assertThat(results).hasSize(50).allMatch(ReserveResult.Reserved.class::isInstance);
        assertThat(results.stream().map(result -> ((ReserveResult.Reserved) result).reservation().id()).distinct())
                .hasSize(1);
        assertStock(warehouse, sku, 1, 1);
    }

    @Test
    void oppositeLineOrdersDoNotDeadlock() throws Exception {
        UUID warehouse = warehouse();
        String a = stock(warehouse, newSku(), 1000);
        String b = stock(warehouse, newSku(), 1000);

        List<ReserveResult> results = inParallel(IntStream.range(0, 200)
                .<Callable<ReserveResult>>mapToObj(buyer -> {
                    List<Line> lines = List.of(new Line(a, 1), new Line(b, 1));
                    return () -> service.reserve(UUID.randomUUID(), buyer % 2 == 0 ? lines : lines.reversed());
                })
                .toList());

        // A deadlock would surface as an exception from one of the calls.
        assertThat(results).hasSize(200).allMatch(ReserveResult.Reserved.class::isInstance);
        assertStock(warehouse, a, 1000, 200);
        assertStock(warehouse, b, 1000, 200);
    }

    @Test
    void commitRacingWithExpiryKeepsThePaidOrder() throws Exception {
        for (int round = 0; round < 50; round++) {
            UUID warehouse = warehouse();
            String sku = stock(warehouse, newSku(), 1);
            UUID order = UUID.randomUUID();
            service.reserve(order, List.of(new Line(sku, 1)));
            jdbc.sql("update reservations set expires_at = now() - interval '1 second' where order_id = :order")
                    .param("order", order).update();

            List<Object> results = inParallel(
                    List.<Callable<Object>>of(() -> service.commit(order), () -> service.expireNext()));

            // Either the commit came first, or it took the expired stock again.
            assertThat(results.getFirst()).isInstanceOf(CommitResult.Committed.class);
            assertStock(warehouse, sku, 1, 1);
        }
    }

    @Test
    void releaseRacingWithReserveStrandsNoStock() throws Exception {
        for (int round = 0; round < 50; round++) {
            UUID warehouse = warehouse();
            String sku = stock(warehouse, newSku(), 1);
            UUID order = UUID.randomUUID();

            inParallel(List.<Callable<Object>>of(
                    () -> service.reserve(order, List.of(new Line(sku, 1))),
                    () -> {
                        service.release(order);
                        return "released";
                    }));

            assertStock(warehouse, sku, 1, 0);
        }
    }

    /** Proves that the checks above can detect overselling: reading first and writing later fails them. */
    @Test
    void readingBeforeWritingOversells() throws Exception {
        jdbc.sql("create table naive_stock (on_hand integer not null, reserved integer not null)").update();
        jdbc.sql("insert into naive_stock values (10, 0)").update();
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        int buyers = 20;
        CyclicBarrier everyoneHasRead = new CyclicBarrier(buyers);

        List<Boolean> results = inParallel(IntStream.range(0, buyers)
                .<Callable<Boolean>>mapToObj(buyer -> () -> transaction.execute(status -> {
                    int reserved = jdbc.sql("select reserved from naive_stock").query(Integer.class).single();
                    await(everyoneHasRead);
                    if (reserved >= 10) {
                        return false;
                    }
                    jdbc.sql("update naive_stock set reserved = :reserved").param("reserved", reserved + 1).update();
                    return true;
                }))
                .toList());

        assertThat(results).hasSize(20).containsOnly(true);
        assertThat(jdbc.sql("select reserved from naive_stock").query(Integer.class).single()).isEqualTo(1);
        jdbc.sql("drop table naive_stock").update();
    }

    /** One thread per task, all released at the same moment. Fails if any task throws. */
    private static <T> List<T> inParallel(List<Callable<T>> tasks) throws Exception {
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try (var threads = Executors.newFixedThreadPool(tasks.size())) {
            for (Callable<T> task : tasks) {
                futures.add(threads.submit(() -> {
                    ready.countDown();
                    start.await();
                    return task.call();
                }));
            }
            ready.await();
            start.countDown();
        }
        List<T> results = new ArrayList<>();
        for (Future<T> future : futures) {
            results.add(future.get());
        }
        return results;
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
