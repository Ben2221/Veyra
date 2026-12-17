package com.veyra.inventory.reservation;

import java.util.List;

public sealed interface CommitResult {

    record Committed(Reservation reservation) implements CommitResult {
    }

    /** The order has no stock, so its payment must be refunded. */
    record Failed(List<String> skus) implements CommitResult {
    }
}
