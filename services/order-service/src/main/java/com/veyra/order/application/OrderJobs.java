package com.veyra.order.application;

import com.veyra.order.infrastructure.IdempotencyKeys;
import com.veyra.order.infrastructure.OrderQueries;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OrderJobs {

    private final OrderSagaService sagas;
    private final IdempotencyKeys keys;

    OrderJobs(OrderSagaService sagas, IdempotencyKeys keys, OrderQueries queries, MeterRegistry meters) {
        this.sagas = sagas;
        this.keys = keys;
        Gauge.builder("veyra.sagas.attention", queries, OrderQueries::countNeedingAttention)
                .description("Orders whose process stopped and needs an operator").register(meters);
    }

    /** One transaction per order, so locks are short. */
    @Scheduled(fixedDelayString = "${veyra.order.deadline-check-interval}",
            initialDelayString = "${veyra.order.deadline-check-interval}")
    void advanceOverdueSagas() {
        while (sagas.advanceNextOverdue()) {
            // Each call handles one.
        }
    }

    @Scheduled(cron = "0 30 3 * * *")
    void deleteOldKeys() {
        keys.deleteOld();
    }
}
