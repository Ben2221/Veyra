package com.veyra.notification.order;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.util.Currency;

record Money(@Min(0) long amountMinor, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {

    /** For example "36.00 USD". Not every currency has two decimal places. */
    String readable() {
        int digits = Math.max(0, Currency.getInstance(currency).getDefaultFractionDigits());
        return BigDecimal.valueOf(amountMinor, digits).toPlainString() + " " + currency;
    }
}
