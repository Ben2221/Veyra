package com.veyra.order.infrastructure;

import com.veyra.platform.web.ApiException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Remembers which order a client's key created. Keys of different customers are unrelated. */
@Repository
public class IdempotencyKeys {

    public record Claim(String requestHash, UUID orderId) {

        public UUID orderFor(String hash) {
            if (!requestHash.equals(hash)) {
                throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                        "The idempotency key was used for a different request.");
            }
            return orderId;
        }
    }

    private final JdbcClient jdbc;

    IdempotencyKeys(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Claim> find(UUID customerId, UUID key) {
        return jdbc.sql("""
                select request_hash, order_id from idempotency_keys where customer_id = :customerId and key = :key
                """)
                .param("customerId", customerId).param("key", key)
                .query((row, number) -> new Claim(row.getString("request_hash"),
                        row.getObject("order_id", UUID.class)))
                .optional();
    }

    /**
     * Waits for a simultaneous transaction that claims the same key.
     *
     * @return false if the key was already taken
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claim(UUID customerId, UUID key, String requestHash, UUID orderId) {
        return jdbc.sql("""
                insert into idempotency_keys (customer_id, key, request_hash, order_id)
                values (:customerId, :key, :requestHash, :orderId)
                on conflict do nothing
                """)
                .param("customerId", customerId).param("key", key)
                .param("requestHash", requestHash).param("orderId", orderId)
                .update() == 1;
    }

    public void deleteOld() {
        jdbc.sql("delete from idempotency_keys where created_at < now() - interval '7 days'").update();
    }
}
