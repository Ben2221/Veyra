package com.veyra.analytics.report;

import com.veyra.platform.web.ApiException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/** Whole days in UTC, both included. */
record DateRange(LocalDate from, LocalDate to) {

    private static final int MAX_DAYS = 366;

    /** The last 30 days if nothing is given. */
    static DateRange of(LocalDate from, LocalDate to) {
        LocalDate end = to == null ? LocalDate.now(ZoneOffset.UTC) : to;
        LocalDate start = from == null ? end.minusDays(29) : from;
        // Limits the work that one request can cause.
        if (start.isAfter(end) || start.plusDays(MAX_DAYS).isBefore(end.plusDays(1))) {
            throw ApiException.badRequest("INVALID_RANGE",
                    "The range must start before it ends and cover at most " + MAX_DAYS + " days.");
        }
        return new DateRange(start, end);
    }

    OffsetDateTime start() {
        return from.atStartOfDay().atOffset(ZoneOffset.UTC);
    }

    /** The first moment that no longer belongs to the range. */
    OffsetDateTime end() {
        return to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC);
    }
}
