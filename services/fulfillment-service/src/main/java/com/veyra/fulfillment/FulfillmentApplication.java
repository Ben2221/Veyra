package com.veyra.fulfillment;

import com.veyra.platform.PlatformConfiguration;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.Inbox;
import com.veyra.platform.messaging.MessagingConfiguration;
import com.veyra.platform.messaging.Outbox;
import com.veyra.platform.messaging.OutboxPublisher;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({PlatformConfiguration.class, AuditLog.class, MessagingConfiguration.class, Outbox.class,
        OutboxPublisher.class, Inbox.class})
public class FulfillmentApplication {

    public static void main(String[] args) {
        SpringApplication.run(FulfillmentApplication.class, args);
    }
}
