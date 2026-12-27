package com.tomato.live.support;

import com.tomato.live.config.AppProperties;
import com.tomato.live.dispatch.DispatchOffer;
import com.tomato.live.dispatch.DispatchOfferRepository;
import com.tomato.live.dispatch.OfferStatus;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderEvent;
import com.tomato.live.order.OrderEventRepository;
import com.tomato.live.order.OrderStatus;
import com.tomato.live.order.PaymentStatus;
import com.tomato.live.tracking.EtaService;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Grounded read-only tool functions called by the AI support agent.
 * Every status, ETA, rider coordinate, and delay diagnosis comes strictly from live DB/store state.
 */
@Component
public class OrderSupportTools {

    private final OrderEventRepository orderEventRepository;
    private final DispatchOfferRepository offerRepository;
    private final LocationStore locationStore;
    private final EtaService etaService;
    private final AppProperties properties;

    public OrderSupportTools(OrderEventRepository orderEventRepository,
                             DispatchOfferRepository offerRepository,
                             LocationStore locationStore,
                             EtaService etaService,
                             AppProperties properties) {
        this.orderEventRepository = orderEventRepository;
        this.offerRepository = offerRepository;
        this.locationStore = locationStore;
        this.etaService = etaService;
        this.properties = properties;
    }

    public Map<String, Object> getOrderStatus(Order order) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_id", order.getId());
        result.put("status", order.getStatus().name());
        result.put("payment_status", order.getPaymentStatus().name());
        result.put("total", order.getTotal());
        result.put("restaurant_id", order.getRestaurantId());
        result.put("rider_id", order.getRiderId());
        result.put("batched", order.isBatched());
        result.put("surge_multiplier", order.getSurgeMultiplier());
        result.put("created_at", order.getCreatedAt().toString());
        result.put("updated_at", order.getUpdatedAt().toString());
        return result;
    }

    public Map<String, Object> getRiderLocationAndEta(Order order) {
        RiderLocation loc = order.getRiderId() != null
                ? locationStore.get(order.getRiderId()).orElse(null)
                : null;
        int eta = etaService.estimateEtaSeconds(order, loc);
        long offlineThreshold = properties.getLocation().getOfflineThresholdSeconds();
        boolean riderOnline = loc != null
                && Duration.between(loc.updatedAt(), Instant.now()).getSeconds() <= offlineThreshold;

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_id", order.getId());
        result.put("rider_assigned", order.getRiderId() != null);
        result.put("rider_id", order.getRiderId());
        result.put("rider_online", riderOnline);
        result.put("eta_seconds", eta);
        result.put("eta_minutes", Math.max(0, Math.round(eta / 60.0)));
        if (loc != null) {
            result.put("lat", loc.lat());
            result.put("lng", loc.lng());
            result.put("last_ping_age_seconds", Duration.between(loc.updatedAt(), Instant.now()).getSeconds());
        }
        return result;
    }

    public Map<String, Object> getDispatchAttempts(Order order) {
        List<DispatchOffer> offers = offerRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        long expiredCount = offers.stream().filter(o -> o.getStatus() == OfferStatus.EXPIRED).count();
        long pendingCount = offers.stream().filter(o -> o.getStatus() == OfferStatus.PENDING).count();
        long acceptedCount = offers.stream().filter(o -> o.getStatus() == OfferStatus.ACCEPTED).count();

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_id", order.getId());
        result.put("total_offers", offers.size());
        result.put("expired_offers", expiredCount);
        result.put("pending_offers", pendingCount);
        result.put("accepted_offers", acceptedCount);
        result.put("dispatch_attempts", order.getDispatchAttempts());
        return result;
    }

    public Map<String, Object> getOrderTimeline(Order order) {
        List<OrderEvent> events = orderEventRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        List<Map<String, Object>> timeline = events.stream()
                .map(e -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("event_type", e.getEventType());
                    row.put("from_status", e.getFromStatus());
                    row.put("to_status", e.getToStatus());
                    row.put("note", e.getNote());
                    row.put("at", e.getCreatedAt().toString());
                    return row;
                })
                .toList();
        return Map.of("order_id", order.getId(), "events", timeline);
    }

    public Map<String, Object> classifyDelayReason(Order order) {
        Instant now = Instant.now();
        List<DispatchOffer> offers = offerRepository.findByOrderIdOrderByCreatedAtAsc(order.getId());
        long expiredOffers = offers.stream().filter(o -> o.getStatus() == OfferStatus.EXPIRED).count();
        long offlineThreshold = properties.getLocation().getOfflineThresholdSeconds();

        DelayReason reason;
        String explanation;
        double confidence;

        if (order.getStatus() == OrderStatus.CANCELLED) {
            reason = DelayReason.ORDER_CANCELLED;
            explanation = "Order was cancelled" + (order.getCancelReason() != null ? ": " + order.getCancelReason() : ".");
            confidence = 1.0;
        } else if (order.getStatus() == OrderStatus.DELIVERED) {
            reason = DelayReason.NO_DELAY;
            explanation = "Order has already been delivered.";
            confidence = 1.0;
        } else if (order.getStatus() == OrderStatus.PLACED && order.getPaymentStatus() != PaymentStatus.SUCCEEDED) {
            reason = DelayReason.AWAITING_PAYMENT;
            explanation = "Order is still waiting for successful payment confirmation (payment_status="
                    + order.getPaymentStatus() + ").";
            confidence = 0.98;
        } else if (order.getStatus() == OrderStatus.ACCEPTED) {
            long prepSeconds = order.getAcceptedAt() != null
                    ? Duration.between(order.getAcceptedAt(), now).getSeconds()
                    : Duration.between(order.getCreatedAt(), now).getSeconds();
            if (prepSeconds > 900) {
                reason = DelayReason.RESTAURANT_PREP_DELAY;
                explanation = "Restaurant has been preparing this order for " + (prepSeconds / 60) + " minutes.";
                confidence = 0.92;
            } else {
                reason = DelayReason.NO_DELAY;
                explanation = "Order is accepted and currently within normal restaurant prep time (" + prepSeconds + "s).";
                confidence = 0.85;
            }
        } else if (order.getStatus() == OrderStatus.READY && order.getRiderId() == null) {
            long waitSeconds = order.getReadyAt() != null
                    ? Duration.between(order.getReadyAt(), now).getSeconds()
                    : 0;
            if (expiredOffers > 0) {
                reason = DelayReason.RIDER_TIMEOUT_REASSIGN;
                explanation = expiredOffers + " rider offer(s) timed out and dispatch is reassigning to the next nearest rider.";
                confidence = 0.95;
            } else if (waitSeconds > 60) {
                reason = DelayReason.RIDER_SEARCH_DELAY;
                explanation = "Order has been READY for " + waitSeconds + "s with no free rider assigned yet.";
                confidence = 0.9;
            } else {
                reason = DelayReason.NO_DELAY;
                explanation = "Order just became READY (" + waitSeconds + "s ago); dispatch is actively offering it to nearby riders.";
                confidence = 0.85;
            }
        } else if (order.getRiderId() != null) {
            Optional<RiderLocation> loc = locationStore.get(order.getRiderId());
            if (loc.isEmpty() || Duration.between(loc.get().updatedAt(), now).getSeconds() > offlineThreshold) {
                reason = DelayReason.RIDER_OFFLINE;
                explanation = "Assigned rider " + order.getRiderId()
                        + " has not sent a location ping within the last " + offlineThreshold + "s.";
                confidence = 0.94;
            } else if (order.getSurgeMultiplier() >= 1.35) {
                reason = DelayReason.TRAFFIC_OR_ROUTE_DELAY;
                explanation = "High city demand/surge (" + order.getSurgeMultiplier() + "x) is slowing delivery ETA.";
                confidence = 0.8;
            } else if (order.getStatus() == OrderStatus.PICKED_UP && order.getPickedUpAt() != null
                    && Duration.between(order.getPickedUpAt(), now).getSeconds() > 1500) {
                reason = DelayReason.TRAFFIC_OR_ROUTE_DELAY;
                explanation = "Order has been in transit for "
                        + (Duration.between(order.getPickedUpAt(), now).getSeconds() / 60) + " minutes.";
                confidence = 0.85;
            } else {
                reason = DelayReason.NO_DELAY;
                explanation = "Rider " + order.getRiderId() + " is online and actively fulfilling the order.";
                confidence = 0.9;
            }
        } else {
            reason = DelayReason.UNKNOWN_DELAY;
            explanation = "No specific bottleneck detected from current order telemetry.";
            confidence = 0.5;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("order_id", order.getId());
        result.put("delay_reason", reason.name());
        result.put("explanation", explanation);
        result.put("confidence", confidence);
        result.put("expired_offers", expiredOffers);
        result.put("surge_multiplier", order.getSurgeMultiplier());
        return result;
    }
}
