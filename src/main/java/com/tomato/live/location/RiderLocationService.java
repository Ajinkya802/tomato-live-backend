package com.tomato.live.location;

import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.common.ApiException;
import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.RiderProfile;
import com.tomato.live.dispatch.RiderProfileRepository;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.tracking.EtaService;
import com.tomato.live.tracking.TrackingHub;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class RiderLocationService {

    private final LocationStore locationStore;
    private final RiderProfileRepository riderProfileRepository;
    private final OrderRepository orderRepository;
    private final EtaService etaService;
    private final TrackingHub trackingHub;
    private final AppProperties properties;

    public RiderLocationService(LocationStore locationStore,
                                RiderProfileRepository riderProfileRepository,
                                OrderRepository orderRepository,
                                EtaService etaService,
                                TrackingHub trackingHub,
                                AppProperties properties) {
        this.locationStore = locationStore;
        this.riderProfileRepository = riderProfileRepository;
        this.orderRepository = orderRepository;
        this.etaService = etaService;
        this.trackingHub = trackingHub;
        this.properties = properties;
    }

    @Transactional
    public Map<String, Object> updateLocation(String riderId,
                                              double lat,
                                              double lng,
                                              Double heading,
                                              Double speedKmh,
                                              AuthenticatedUser caller) {
        if (!caller.isAdmin() && (!caller.isRider() || !caller.id().equals(riderId))) {
            throw ApiException.forbidden("FORBIDDEN", "Only the rider or an admin can publish location updates");
        }
        if (!GeoUtils.isValidCoordinates(lat, lng)) {
            throw ApiException.badRequest("INVALID_COORDINATES", "Latitude must be [-90, 90] and longitude [-180, 180]");
        }

        Instant now = Instant.now();
        RiderLocation loc = new RiderLocation(riderId, lat, lng, heading, speedKmh, now);
        locationStore.upsert(loc);

        RiderProfile profile = riderProfileRepository.findById(riderId)
                .orElseGet(() -> new RiderProfile(riderId, 2));
        profile.setOnline(true);
        profile.setLastPingAt(now);
        profile.setLastLat(lat);
        profile.setLastLng(lng);
        riderProfileRepository.save(profile);

        // Fan out live rider position + refreshed ETA to all active orders assigned to this rider
        List<Order> activeOrders = orderRepository.findByRiderIdAndStatusIn(
                riderId, List.of(OrderStatus.READY, OrderStatus.PICKED_UP));
        for (Order order : activeOrders) {
            int etaSeconds = etaService.estimateEtaSeconds(order, loc);
            order.setEtaSeconds(etaSeconds);
            order.touch();
            orderRepository.save(order);

            trackingHub.publish(order.getId(), "location", Map.of(
                    "rider_id", riderId,
                    "lat", lat,
                    "lng", lng,
                    "heading", heading != null ? heading : 0.0,
                    "speed_kmh", speedKmh != null ? speedKmh : 0.0,
                    "eta_seconds", etaSeconds,
                    "updated_at", now.toString()
            ));
        }

        return Map.of(
                "rider_id", riderId,
                "lat", lat,
                "lng", lng,
                "online", true,
                "updated_at", now.toString(),
                "active_orders_notified", activeOrders.size()
        );
    }

    @Transactional
    public int markSilentRidersOffline() {
        Instant cutoff = Instant.now().minusSeconds(properties.getLocation().getOfflineThresholdSeconds());
        List<String> evicted = locationStore.evictOfflineOlderThan(cutoff);

        List<RiderProfile> staleDb = riderProfileRepository.findByOnlineTrueAndLastPingAtBefore(cutoff);
        for (RiderProfile rider : staleDb) {
            rider.setOnline(false);
            riderProfileRepository.save(rider);
        }
        return Math.max(evicted.size(), staleDb.size());
    }
}
