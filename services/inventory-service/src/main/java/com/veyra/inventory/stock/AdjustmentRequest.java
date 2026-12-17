package com.veyra.inventory.stock;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** @param quantityDelta positive to add stock, negative to remove it */
record AdjustmentRequest(
        @NotNull UUID warehouseId,
        @NotNull @Size(max = 64) @Pattern(regexp = "[A-Z0-9]+(-[A-Z0-9]+)*") String sku,
        @NotNull @Min(-1_000_000) @Max(1_000_000) Integer quantityDelta,
        @NotNull Reason reason) {

    enum Reason { RECEIVED, COUNT_CORRECTION, DAMAGED, LOST, RETURNED }
}
