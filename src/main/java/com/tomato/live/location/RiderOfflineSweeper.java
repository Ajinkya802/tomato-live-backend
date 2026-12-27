package com.tomato.live.location;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Marks riders offline when they have sent no location ping for 60 seconds (configurable).
 */
@Component
public class RiderOfflineSweeper {

    private static final Logger log = LoggerFactory.getLogger(RiderOfflineSweeper.class);

    private final RiderLocationService riderLocationService;

    public RiderOfflineSweeper(RiderLocationService riderLocationService) {
        this.riderLocationService = riderLocationService;
    }

    @Scheduled(fixedDelay = 5000)
    public void sweepOfflineRiders() {
        try {
            int offlined = riderLocationService.markSilentRidersOffline();
            if (offlined > 0) {
                log.info("Marked {} silent rider(s) offline", offlined);
            }
        } catch (Exception ex) {
            log.warn("Rider offline sweeper error: {}", ex.getMessage());
        }
    }
}
