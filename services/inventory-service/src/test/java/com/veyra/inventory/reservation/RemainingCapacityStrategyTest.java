package com.veyra.inventory.reservation;

import static org.assertj.core.api.Assertions.assertThat;

import com.veyra.inventory.reservation.AllocationStrategy.Candidate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RemainingCapacityStrategyTest {

    private final AllocationStrategy strategy = new RemainingCapacityStrategy();

    @Test
    void prefersUnusedCapacityThenPriority() {
        Candidate busy = candidate(1, 500, 450);
        Candidate idle = candidate(3, 200, 0);
        Candidate idleAndPreferred = candidate(2, 300, 100);
        Candidate overloaded = candidate(0, 100, 130);

        assertThat(strategy.rank(List.of(overloaded, busy, idle, idleAndPreferred)))
                .containsExactly(idleAndPreferred, idle, busy, overloaded);
    }

    private static Candidate candidate(int priority, int dailyCapacity, int openOrders) {
        return new Candidate(UUID.randomUUID(), priority, dailyCapacity, openOrders);
    }
}
