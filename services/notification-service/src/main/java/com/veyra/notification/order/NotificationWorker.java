package com.veyra.notification.order;

import com.veyra.notification.email.EmailSender;
import com.veyra.notification.order.NotificationRepository.Due;
import com.veyra.platform.messaging.Correlation;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends what the listeners have stored. A slow mail server therefore delays only emails, and never
 * the messages in Kafka.
 *
 * <p>An email can be sent twice if the service stops between sending and recording it. The
 * alternative, recording first, could lose one, which is worse.
 */
@Component
class NotificationWorker {

    static final int MAX_ATTEMPTS = 10;
    private static final Logger log = LoggerFactory.getLogger(NotificationWorker.class);

    private final NotificationRepository notifications;
    private final EmailSender sender;
    private final Duration retryInterval;

    NotificationWorker(NotificationRepository notifications, EmailSender sender, MeterRegistry meters,
            @Value("${veyra.notification.retry-interval}") Duration retryInterval) {
        this.notifications = notifications;
        this.sender = sender;
        this.retryInterval = retryInterval;
        Gauge.builder("veyra.notifications.stuck", notifications, NotificationRepository::countStuck)
                .description("Emails that could not be sent and need an operator").register(meters);
    }

    @Scheduled(fixedDelayString = "${veyra.notification.worker-interval}")
    void sendDue() {
        for (Optional<Due> due = notifications.claimNext(retryInterval); due.isPresent();
                due = notifications.claimNext(retryInterval)) {
            Due notification = due.get();
            Correlation.with(notification.correlationId(), () -> send(notification));
        }
    }

    private void send(Due notification) {
        NotificationType type = notification.type();
        try {
            sender.send(new EmailSender.Email(notification.id(), notification.email(),
                    type.subject(notification.orderNumber()),
                    type.text(notification.orderNumber(), notification.details())));
        } catch (RuntimeException e) {
            boolean giveUp = notification.attempts() >= MAX_ATTEMPTS;
            // Only the type of the error: its message can contain the customer's address.
            String error = rootCause(e).getClass().getSimpleName();
            log.warn("Attempt {} to send notification {} failed{}: {}", notification.attempts(), notification.id(),
                    giveUp ? " and was the last" : "", error);
            notifications.markFailed(notification.id(), error, giveUp);
            return;
        }
        notifications.markSent(notification.id());
        log.info("Sent notification {} of type {}", notification.id(), type);
    }

    @Scheduled(cron = "0 45 3 * * *")
    void deleteOldContacts() {
        log.info("Deleted the contact details of {} old order(s)", notifications.deleteOldContacts());
    }

    private static Throwable rootCause(Throwable failure) {
        Throwable cause = failure;
        while (cause.getCause() != null) {
            cause = cause.getCause();
        }
        return cause;
    }
}
