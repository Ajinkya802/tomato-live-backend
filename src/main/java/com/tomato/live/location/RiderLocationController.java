package com.tomato.live.location;

import com.tomato.live.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/riders")
@Tag(name = "Rider Location", description = "High-frequency rider GPS ingestion and offline detection")
public class RiderLocationController {

    private final RiderLocationService locationService;

    public RiderLocationController(RiderLocationService locationService) {
        this.locationService = locationService;
    }

    public record LocationPingRequest(
            @NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
            @NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
            Double heading,
            Double speedKmh
    ) {}

    @PostMapping("/{id}/location")
    @Operation(summary = "Ingest a rider GPS ping (expected every ~5 seconds)")
    public Map<String, Object> pingLocation(@PathVariable("id") String riderId,
                                            @Valid @RequestBody LocationPingRequest request,
                                            @AuthenticationPrincipal AuthenticatedUser caller) {
        return locationService.updateLocation(
                riderId, request.lat(), request.lng(), request.heading(), request.speedKmh(), caller);
    }
}
