package com.veyra.payment;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

public record Money(@Min(0) long amountMinor, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {
}
