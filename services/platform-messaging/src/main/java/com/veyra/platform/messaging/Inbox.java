package com.veyra.platform.messaging;

import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Makes the effect of a message on this service's database happen once, however often it is delivered. */
public class Inbox {

    private static final Logger log = LoggerFactory.getLogger(Inbox.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final String consumer;

    public Inbox(JdbcClient jdbc, PlatformTransactionManager transactions,
            @Value("${spring.kafka.consumer.group-id}") String consumer) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.consumer = consumer;
    }

    /**
     * Runs the handler in the transaction that records the event ID. If the handler fails, the
     * record disappears with its changes, so the next delivery tries again.
     */
    public Consumer<Message> once(Consumer<Message> handler) {
        return message -> transaction.executeWithoutResult(status -> {
            int added = jdbc.sql("""
                    insert into processed_messages (consumer, event_id) values (:consumer, :eventId)
                    on conflict do nothing
                    """)
                    .param("consumer", consumer).param("eventId", message.eventId()).update();
            if (added == 0) {
                log.info("Skipped a message that was already processed");
                return;
            }
            handler.accept(message);
        });
    }

    /** Kept for longer than any topic keeps messages, or a replayed one could have a second effect. */
    @Scheduled(cron = "0 15 3 * * *")
    public void deleteOldRecords() {
        jdbc.sql("delete from processed_messages where processed_at < now() - interval '14 days'").update();
    }
}
