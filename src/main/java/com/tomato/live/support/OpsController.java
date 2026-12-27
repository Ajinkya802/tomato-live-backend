package com.tomato.live.support;

import com.tomato.live.dispatch.DispatchQueue;
import com.tomato.live.dispatch.SurgePricingService;
import com.tomato.live.location.LocationStore;
import com.tomato.live.tracking.TrackingHub;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;

@RestController
@RequestMapping("/api/ops")
@Tag(name = "Ops", description = "Operations telemetry, surge factor, and delay classification")
public class OpsController {

    private final AiSupportService aiSupportService;
    private final SurgePricingService surgePricingService;
    private final DispatchQueue dispatchQueue;
    private final LocationStore locationStore;
    private final TrackingHub trackingHub;

    public OpsController(AiSupportService aiSupportService,
                         SurgePricingService surgePricingService,
                         DispatchQueue dispatchQueue,
                         LocationStore locationStore,
                         TrackingHub trackingHub) {
        this.aiSupportService = aiSupportService;
        this.surgePricingService = surgePricingService;
        this.dispatchQueue = dispatchQueue;
        this.locationStore = locationStore;
        this.trackingHub = trackingHub;
    }

    @GetMapping("/delays")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Classify delay reasons across all active orders (Admin only)")
    public SupportDtos.OpsDelaysResponse delays() {
        return aiSupportService.getOpsDelaySummary();
    }

    @GetMapping("/metrics")
    @PreAuthorize("hasRole('ADMIN')")
    @Operation(summary = "Live dispatch queue depth, online riders, surge multiplier, and SSE subscribers")
    public Map<String, Object> metrics() {
        return Map.of(
                "dispatch_queue_depth", dispatchQueue.size(),
                "online_riders", locationStore.countOnline(Instant.now().minusSeconds(60)),
                "surge_multiplier", surgePricingService.currentMultiplier(),
                "sse_subscribers", trackingHub.subscriberCount(),
                "timestamp", Instant.now().toString()
        );
    }
}
