package com.veyra.order.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Unknown fields are ignored, because Catalog may add some. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Money(@Min(0) long amountMinor, @NotNull @Pattern(regexp = "[A-Z]{3}") String currency) {
}
