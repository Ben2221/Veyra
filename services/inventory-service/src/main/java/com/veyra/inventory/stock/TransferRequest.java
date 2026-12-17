package com.veyra.inventory.stock;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

record TransferRequest(
        @NotNull UUID sourceWarehouseId,
        @NotNull UUID targetWarehouseId,
        @NotNull String sku,
        @NotNull @Min(1) @Max(1_000_000) Integer quantity) {

    boolean describes(Transfer transfer) {
        return transfer.sourceWarehouseId().equals(sourceWarehouseId)
                && transfer.targetWarehouseId().equals(targetWarehouseId)
                && transfer.sku().equals(sku)
                && transfer.quantity() == quantity;
    }
}
