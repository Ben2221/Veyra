package com.veyra.platform.messaging;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.LoggingProducerListener;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * Imported by every service that uses Kafka. A service with a database also imports
 * {@link Outbox} and {@link OutboxPublisher} if it sends messages, and {@link Inbox} if it
 * must process each message once.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@Import({MessageDispatcher.class, DeadLetters.class, DeadLetterController.class})
public class MessagingConfiguration {

    private static final Logger log = LoggerFactory.getLogger(MessagingConfiguration.class);
    private static final int RETRIES = 5;

    /**
     * Retries block the partition on purpose: skipping ahead would let a later message of the
     * same order overtake this one. The last retry is followed by the dead letter topic.
     */
    @Bean
    DefaultErrorHandler messageErrorHandler(KafkaTemplate<String, String> kafka, MeterRegistry meters,
            @Value("${spring.kafka.consumer.group-id}") String consumer,
            @Value("${veyra.messaging.retry-interval}") Duration firstInterval) {
        Counter deadLetters = Counter.builder("veyra.dead.letters")
                .description("Messages moved to a dead letter topic").register(meters);
        // The partition is chosen by key, because a dead letter topic has fewer of them.
        DeadLetterPublishingRecoverer toDeadLetters = new DeadLetterPublishingRecoverer(kafka,
                (record, exception) -> new TopicPartition(record.topic() + "." + consumer + ".dlt", -1));

        ExponentialBackOff backOff = new ExponentialBackOff(firstInterval.toMillis(), 2);
        backOff.setMaxAttempts(RETRIES);
        DefaultErrorHandler handler = new DefaultErrorHandler((record, exception) -> {
            toDeadLetters.accept(record, exception);
            deadLetters.increment();
            log.error("Moved offset {} of {}-{} to the dead letter topic", record.offset(), record.topic(),
                    record.partition(), exception);
        }, backOff);
        handler.addNotRetryableExceptions(UnprocessableMessageException.class);
        return handler;
    }

    /** Replaces the default, which writes part of a message that could not be sent into the log. */
    @Bean
    LoggingProducerListener<Object, Object> kafkaProducerListener() {
        LoggingProducerListener<Object, Object> listener = new LoggingProducerListener<>();
        listener.setIncludeContents(false);
        return listener;
    }
}
