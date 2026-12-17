package com.veyra.notification;

import com.veyra.platform.PlatformConfiguration;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.MessagingConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Sends no Kafka messages, so it has no outbox. */
@SpringBootApplication
@Import({PlatformConfiguration.class, AuditLog.class, MessagingConfiguration.class, Inbox.class})
public class NotificationApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationApplication.class, args);
    }
}
