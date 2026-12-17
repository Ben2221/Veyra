package com.veyra.inventory.reservation;

import java.util.List;
import java.util.UUID;

/** Decides which of the warehouses that could fill an order is tried first. */
interface AllocationStrategy {

    record Candidate(UUID warehouseId, int priority, int dailyCapacity, int openOrders) {
    }

    List<Candidate> rank(List<Candidate> candidates);
}
