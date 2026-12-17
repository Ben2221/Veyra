package com.veyra.inventory.reservation;

import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Prefers the warehouse with the most unused capacity today, then the lower priority number.
 * A warehouse that is over capacity comes last but is not excluded: a late parcel is better
 * than a refused order.
 */
@Component
class RemainingCapacityStrategy implements AllocationStrategy {

    private static final Comparator<Candidate> ORDER = Comparator
            .comparingInt((Candidate candidate) -> candidate.openOrders() - candidate.dailyCapacity())
            .thenComparingInt(Candidate::priority)
            .thenComparing(Candidate::warehouseId);

    @Override
    public List<Candidate> rank(List<Candidate> candidates) {
        return candidates.stream().sorted(ORDER).toList();
    }
}
