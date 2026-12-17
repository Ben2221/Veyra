package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.veyra.inventory.InventoryTest;
import com.veyra.inventory.reservation.Reservation.Line;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

/** The only test in which the schedule runs. Its context is closed, so that it cannot disturb the others. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.flyway.locations=classpath:db/migration,classpath:db/seed",
        "veyra.inventory.reservation-lifetime=PT1S",
        "veyra.inventory.expiry-interval=PT0.2S"})
@DirtiesContext
class ReservationExpiryJobIT extends InventoryTest {

    @Autowired
    ReservationService service;

    @Test
    void returnsStockWithoutBeingAsked() throws Exception {
        UUID warehouse = warehouse();
        String sku = stock(warehouse, newSku(), 5);
        service.reserve(UUID.randomUUID(), List.of(new Line(sku, 2)));

        Instant deadline = Instant.now().plus(Duration.ofSeconds(20));
        while (reserved(sku) > 0 && Instant.now().isBefore(deadline)) {
            Thread.sleep(100);
        }

        assertStock(warehouse, sku, 5, 0);
        assertThat(jdbc.sql("""
                select r.status from reservations r join reservation_lines l on l.reservation_id = r.id
                where l.sku = :sku
                """).param("sku", sku).query(String.class).single()).isEqualTo("EXPIRED");
    }

    private int reserved(String sku) {
        return jdbc.sql("select reserved from stock_items where sku = :sku").param("sku", sku)
                .query(Integer.class).single();
    }
}
