package com.veyra.inventory.reservation;

import java.util.List;

public sealed interface ReserveResult {

    record Reserved(Reservation reservation) implements ReserveResult {
    }

    /** Nothing was held. */
    record Rejected(Reason reason, List<String> skus) implements ReserveResult {
    }

    enum Reason { INSUFFICIENT_STOCK, UNKNOWN_SKU, ORDER_ALREADY_RELEASED }
}
