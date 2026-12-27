package com.tomato.live.tracking;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderStatus;
import org.springframework.stereotype.Service;

/**
 * Computes realistic dynamic ETA in seconds based on order stage, rider position,
 * average city delivery speed, prep buffer, and current surge factor.
 */
@Service
public class EtaService {

    private final AppProperties properties;

    public EtaService(AppProperties properties) {
        this.properties = properties;
    }

    public int estimateEtaSeconds(Order order, RiderLocation riderLocation) {
        if (order.getStatus() == OrderStatus.DELIVERED || order.getStatus() == OrderStatus.CANCELLED) {
            return 0;
        }
        double speedKmh = Math.max(8.0, properties.getDispatch().getAvgSpeedKmh());
        if (riderLocation != null && riderLocation.speedKmh() != null && riderLocation.speedKmh() >= 5.0) {
            // Blend reported speed with baseline city speed to avoid noisy spikes
            speedKmh = 0.6 * speedKmh + 0.4 * Math.min(45.0, riderLocation.speedKmh());
        }
        // Traffic/surge slightly increases travel time
        double surgePenalty = 1.0 + Math.max(0.0, order.getSurgeMultiplier() - 1.0) * 0.25;

        double pickupToDropKm = GeoUtils.haversineKm(
                order.getPickupLat(), order.getPickupLng(),
                order.getDropoffLat(), order.getDropoffLng()
        );
        int prepSeconds = properties.getDispatch().getPrepBufferMinutes() * 60;

        return switch (order.getStatus()) {
            case PLACED -> prepSeconds + 180 + travelSeconds(pickupToDropKm, speedKmh, surgePenalty);
            case ACCEPTED -> prepSeconds + travelSeconds(pickupToDropKm, speedKmh, surgePenalty);
            case READY -> {
                if (riderLocation != null) {
                    double toPickupKm = GeoUtils.haversineKm(
                            riderLocation.lat(), riderLocation.lng(),
                            order.getPickupLat(), order.getPickupLng()
                    );
                    yield 120 + travelSeconds(toPickupKm + pickupToDropKm, speedKmh, surgePenalty);
                }
                yield 240 + travelSeconds(pickupToDropKm, speedKmh, surgePenalty);
            }
            case PICKED_UP -> {
                if (riderLocation != null) {
                    double toDropKm = GeoUtils.haversineKm(
                            riderLocation.lat(), riderLocation.lng(),
                            order.getDropoffLat(), order.getDropoffLng()
                    );
                    yield Math.max(30, travelSeconds(toDropKm, speedKmh, surgePenalty));
                }
                yield Math.max(60, travelSeconds(pickupToDropKm, speedKmh, surgePenalty));
            }
            default -> 0;
        };
    }

    private int travelSeconds(double km, double speedKmh, double surgePenalty) {
        double hours = (Math.max(0.05, km) * 1.25 * surgePenalty) / speedKmh; // 1.25x road tortuosity factor
        return (int) Math.round(hours * 3600.0);
    }
}
