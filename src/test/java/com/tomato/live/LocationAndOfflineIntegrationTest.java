package com.tomato.live;

import com.tomato.live.config.AppProperties;
import com.tomato.live.location.InMemoryGridLocationStore;
import com.tomato.live.location.LocationStore;
import com.tomato.live.location.RiderLocation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LocationAndOfflineIntegrationTest {

    @Test
    void nearestRiderSortedAndSilentRidersExcluded() {
        AppProperties props = new AppProperties();
        InMemoryGridLocationStore store = new InMemoryGridLocationStore(props);
        Instant now = Instant.now();

        store.upsert(new RiderLocation("r_far", 12.9900, 77.6100, 0.0, 20.0, now));
        store.upsert(new RiderLocation("r_near", 12.9720, 77.5950, 0.0, 20.0, now));
        store.upsert(new RiderLocation("r_silent", 12.9717, 77.5947, 0.0, 20.0, now.minusSeconds(90)));

        Instant cutoff = now.minusSeconds(60);
        List<LocationStore.NearbyRider> nearby = store.findNearby(12.9716, 77.5946, 5.0, cutoff);

        assertEquals(2, nearby.size(), "Silent rider (>60s) must be excluded");
        assertEquals("r_near", nearby.get(0).location().riderId());
        assertEquals("r_far", nearby.get(1).location().riderId());

        List<String> evicted = store.evictOfflineOlderThan(cutoff);
        assertEquals(List.of("r_silent"), evicted);
        assertTrue(store.get("r_silent").isEmpty());
        assertEquals(2, store.countOnline(cutoff));
    }
}
