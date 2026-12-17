package com.veyra.analytics;

import com.veyra.platform.PlatformConfiguration;
import com.veyra.platform.audit.AuditLog;
import com.veyra.platform.messaging.MessagingConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

/** Only listens. It has no outbox, and no inbox because recording the same fact twice changes nothing. */
@SpringBootApplication
@Import({PlatformConfiguration.class, AuditLog.class, MessagingConfiguration.class})
public class AnalyticsApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnalyticsApplication.class, args);
    }
}
