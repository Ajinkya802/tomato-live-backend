package com.tomato.live.dispatch;

import com.tomato.live.auth.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/riders/{id}/offers")
@Tag(name = "Dispatch", description = "Rider dispatch offers and race-safe acceptance")
public class DispatchController {

    private final DispatchService dispatchService;

    public DispatchController(DispatchService dispatchService) {
        this.dispatchService = dispatchService;
    }

    @GetMapping
    @Operation(summary = "List pending dispatch offers for a rider")
    public OfferDtos.RiderOffersResponse getOffers(@PathVariable("id") String riderId,
                                                   @AuthenticationPrincipal AuthenticatedUser caller) {
        return dispatchService.getPendingOffers(riderId, caller);
    }

    @PostMapping("/{offerId}/accept")
    @Operation(summary = "Accept a dispatch offer atomically with row locks and timeout enforcement")
    public OfferDtos.AcceptOfferResponse acceptOffer(@PathVariable("id") String riderId,
                                                     @PathVariable("offerId") String offerId,
                                                     @AuthenticationPrincipal AuthenticatedUser caller) {
        return dispatchService.acceptOffer(riderId, offerId, caller);
    }
}
