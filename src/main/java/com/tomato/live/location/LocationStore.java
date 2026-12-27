package com.tomato.live.location;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface LocationStore {

    record NearbyRider(RiderLocation location, double distanceKm) {}

    void upsert(RiderLocation location);

    Optional<RiderLocation> get(String riderId);

    List<NearbyRider> findNearby(double lat, double lng, double radiusKm, Instant onlineCutoff);

    List<String> evictOfflineOlderThan(Instant cutoff);

    long countOnline(Instant onlineCutoff);
}
