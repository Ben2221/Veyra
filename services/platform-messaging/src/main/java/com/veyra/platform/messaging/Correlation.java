package com.veyra.platform.messaging;

import com.veyra.platform.Ids;
import com.veyra.platform.web.CorrelationIdFilter;
import java.util.UUID;
import org.slf4j.MDC;

/** The ID that links all requests, messages and log lines of one business flow. */
public final class Correlation {

    private Correlation() {
    }

    /** The ID of the current request or message, or a new one if nothing set it. */
    public static UUID current() {
        String id = MDC.get(CorrelationIdFilter.MDC_KEY);
        return id == null ? Ids.next() : UUID.fromString(id);
    }

    /** Lets a scheduled job continue a flow that began earlier. */
    public static void with(UUID id, Runnable action) {
        if (id == null) {
            action.run();
            return;
        }
        try (MDC.MDCCloseable _ = MDC.putCloseable(CorrelationIdFilter.MDC_KEY, id.toString())) {
            action.run();
        }
    }
}
