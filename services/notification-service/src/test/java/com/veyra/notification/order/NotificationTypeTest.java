package com.veyra.notification.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class NotificationTypeTest {

    /** The listeners know these values. A misspelled placeholder would reach the customer. */
    @ParameterizedTest
    @EnumSource(NotificationType.class)
    void everyPlaceholderIsFilled(NotificationType type) {
        String text = type.text("VYR-1", Map.of("amount", "36.00 USD", "carrier", "Sample", "trackingNumber", "T-1"));
        assertThat(text).startsWith("Hello,\n\n").contains("VYR-1").doesNotContain("{", "}");
        assertThat(type.subject("VYR-1")).endsWith("(VYR-1)");
    }

    @ParameterizedTest
    @CsvSource({"3600, USD, 36.00 USD", "5, EUR, 0.05 EUR", "3600, JPY, 3600 JPY", "1234567, KWD, 1234.567 KWD"})
    void writesAmountsInTheUnitOfTheirCurrency(long amountMinor, String currency, String expected) {
        assertThat(new Money(amountMinor, currency).readable()).isEqualTo(expected);
    }

    @Test
    void tellsWhereTheParcelIs() {
        assertThat(NotificationType.ORDER_SHIPPED.text("VYR-1", Map.of("carrier", "Sample", "trackingNumber", "T-1")))
                .contains("Carrier: Sample\nTracking number: T-1");
    }
}
