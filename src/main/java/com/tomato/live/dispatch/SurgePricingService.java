package com.tomato.live.dispatch;

import com.tomato.live.config.AppProperties;
import com.tomato.live.location.LocationStore;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import org.springframework.stereotype.Service;

import java.time.Instant;

/**
 * Bonus: Surge-aware pricing & dispatch factor derived from live demand/supply ratio.
 */
@Service
public class SurgePricingService {

    private final OrderRepository orderRepository;
    private final LocationStore locationStore;
    private final AppProperties properties;

    public SurgePricingService(OrderRepository orderRepository,
                               LocationStore locationStore,
                               AppProperties properties) {
        this.orderRepository = orderRepository;
        this.locationStore = locationStore;
        this.properties = properties;
    }

    public double currentMultiplier() {
        long pendingReady = orderRepository.countByStatusAndRiderIdIsNull(OrderStatus.READY);
        Instant cutoff = Instant.now().minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
        long onlineRiders = Math.max(1L, locationStore.countOnline(cutoff));
        double ratio = (double) pendingReady / (double) onlineRiders;

        double multiplier;
        if (ratio <= 0.5) {
            multiplier = 1.0;
        } else if (ratio <= 1.0) {
            multiplier = 1.15;
        } else if (ratio <= 1.5) {
            multiplier = 1.35;
        } else if (ratio <= 2.5) {
            multiplier = 1.6;
        } else {
            multiplier = 2.0;
        }
        return Math.round(multiplier * 100.0) / 100.0;
    }
}
