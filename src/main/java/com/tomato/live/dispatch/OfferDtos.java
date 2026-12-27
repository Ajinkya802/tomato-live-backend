package com.tomato.live.dispatch;

import java.time.Instant;
import java.util.List;

public final class OfferDtos {

    private OfferDtos() {}

    /**
     * Required contract: GET /api/riders/:id/offers returns {"offers": [{"offer_id", "order_id", ...}]}
     */
    public record RiderOfferItem(
            String offerId,
            String orderId,
            OfferStatus status,
            double distanceKm,
            double surgeMultiplier,
            boolean batched,
            int attemptNumber,
            Instant expiresAt
    ) {}

    public record RiderOffersResponse(List<RiderOfferItem> offers) {}

    public record AcceptOfferResponse(
            String offerId,
            String orderId,
            String riderId,
            OfferStatus offerStatus,
            String orderStatus,
            boolean batched,
            int riderActiveOrders,
            int riderCapacity,
            Integer etaSeconds
    ) {}
}
