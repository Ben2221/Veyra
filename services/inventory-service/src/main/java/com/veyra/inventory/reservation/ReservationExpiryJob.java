package com.veyra.inventory.reservation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class ReservationExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(ReservationExpiryJob.class);

    private final ReservationService reservations;

    ReservationExpiryJob(ReservationService reservations) {
        this.reservations = reservations;
    }

    /** One transaction per reservation, so locks are short and a failure affects only one. */
    @Scheduled(fixedDelayString = "${veyra.inventory.expiry-interval}",
            initialDelayString = "${veyra.inventory.expiry-interval}")
    void expireOverdue() {
        int expired = 0;
        while (reservations.expireNext()) {
            expired++;
        }
        if (expired > 0) {
            log.info("Expired {} reservations", expired);
        }
    }
}
