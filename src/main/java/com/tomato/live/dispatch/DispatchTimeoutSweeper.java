package com.tomato.live.dispatch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Periodically expires timed-out offers (30s default) and retries READY unassigned orders.
 */
@Component
public class DispatchTimeoutSweeper {

    private static final Logger log = LoggerFactory.getLogger(DispatchTimeoutSweeper.class);

    private final DispatchService dispatchService;

    public DispatchTimeoutSweeper(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @Scheduled(fixedDelay = 1000)
    public void sweepExpiredOffersAndRetry() {
        try {
            int expired = dispatchService.expireTimedOutOffers();
            if (expired > 0) {
                log.info("Expired {} timed-out dispatch offer(s)", expired);
            }
            dispatchService.requeueUnassignedReadyOrders();
        } catch (Exception ex) {
            log.warn("Dispatch sweeper error: {}", ex.getMessage());
        }
    }
}
