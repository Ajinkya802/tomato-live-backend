package com.tomato.live.tracking;

import com.tomato.live.auth.AuthenticatedUser;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import com.tomato.live.order.Order;
import com.tomato.live.order.OrderService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/orders")
@Tag(name = "Live Tracking", description = "Server-Sent Events (SSE) realtime order and ETA stream")
public class TrackingController {

    private final OrderService orderService;
    private final LocationStore locationStore;
    private final EtaService etaService;
    private final TrackingHub trackingHub;

    public TrackingController(OrderService orderService,
                              LocationStore locationStore,
                              EtaService etaService,
                              TrackingHub trackingHub) {
        this.orderService = orderService;
        this.locationStore = locationStore;
        this.etaService = etaService;
        this.trackingHub = trackingHub;
    }

    @GetMapping(value = "/{id}/track", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    @Operation(summary = "Subscribe to live SSE updates (status, rider location, ETA) for an order")
    public SseEmitter trackOrder(@PathVariable("id") String orderId,
                                 @AuthenticationPrincipal AuthenticatedUser caller) {
        Order order = orderService.getAuthorizedOrder(orderId, caller);
        RiderLocation riderLoc = order.getRiderId() != null
                ? locationStore.get(order.getRiderId()).orElse(null)
                : null;
        int eta = etaService.estimateEtaSeconds(order, riderLoc);

        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", order.getId());
        snapshot.put("status", order.getStatus().name());
        snapshot.put("payment_status", order.getPaymentStatus().name());
        snapshot.put("eta_seconds", eta);
        if (order.getRiderId() != null) {
            snapshot.put("rider_id", order.getRiderId());
        }
        if (riderLoc != null) {
            snapshot.put("location", Map.of(
                    "lat", riderLoc.lat(),
                    "lng", riderLoc.lng(),
                    "updated_at", riderLoc.updatedAt().toString()
            ));
        }
        return trackingHub.subscribe(orderId, TrackingEvent.of("snapshot", orderId, snapshot));
    }
}
