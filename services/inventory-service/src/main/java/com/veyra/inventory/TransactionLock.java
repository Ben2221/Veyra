package com.veyra.inventory;

import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serialises work on a key for which no row may exist yet, so that there is nothing to lock
 * with SELECT FOR UPDATE. PostgreSQL releases the lock when the transaction ends.
 */
@Component
public class TransactionLock {

    private final JdbcClient jdbc;

    public TransactionLock(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void acquire(UUID key) {
        jdbc.sql("select 1 from pg_advisory_xact_lock(hashtextextended(:key, 0))")
                .param("key", key.toString())
                .query(Integer.class).single();
    }
}
