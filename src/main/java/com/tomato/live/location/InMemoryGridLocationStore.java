package com.tomato.live.location;

import com.tomato.live.common.GeoUtils;
import com.tomato.live.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * High-throughput in-memory spatial grid index for rider location pings.
 * Writes are O(1); radius queries scan only overlapping grid cells and sort by Haversine distance.
 */
@Component
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "false", matchIfMissing = true)
public class InMemoryGridLocationStore implements LocationStore {

    private final double cellSizeDeg;
    private final ConcurrentHashMap<String, RiderLocation> locations = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> riderCells = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Set<String>> grid = new ConcurrentHashMap<>();

    public InMemoryGridLocationStore(AppProperties properties) {
        double configured = properties.getLocation().getGridCellDegrees();
        this.cellSizeDeg = configured > 0 ? configured : 0.02;
    }

    @Override
    public void upsert(RiderLocation location) {
        String riderId = location.riderId();
        long newCell = cellKey(location.lat(), location.lng());
        locations.put(riderId, location);

        Long prevCell = riderCells.put(riderId, newCell);
        if (prevCell == null || prevCell != newCell) {
            if (prevCell != null) {
                removeFromCell(prevCell, riderId);
            }
            grid.computeIfAbsent(newCell, k -> ConcurrentHashMap.newKeySet()).add(riderId);
        }
    }

    @Override
    public Optional<RiderLocation> get(String riderId) {
        return Optional.ofNullable(locations.get(riderId));
    }

    @Override
    public List<NearbyRider> findNearby(double lat, double lng, double radiusKm, Instant onlineCutoff) {
        double latDelta = radiusKm / 111.0;
        double cosLat = Math.max(0.1, Math.cos(Math.toRadians(lat)));
        double lngDelta = radiusKm / (111.0 * cosLat);

        int minLatIdx = (int) Math.floor((lat - latDelta) / cellSizeDeg);
        int maxLatIdx = (int) Math.floor((lat + latDelta) / cellSizeDeg);
        int minLngIdx = (int) Math.floor((lng - lngDelta) / cellSizeDeg);
        int maxLngIdx = (int) Math.floor((lng + lngDelta) / cellSizeDeg);

        List<NearbyRider> results = new ArrayList<>();
        for (int latIdx = minLatIdx; latIdx <= maxLatIdx; latIdx++) {
            for (int lngIdx = minLngIdx; lngIdx <= maxLngIdx; lngIdx++) {
                Set<String> bucket = grid.get(pack(latIdx, lngIdx));
                if (bucket == null || bucket.isEmpty()) continue;
                for (String riderId : bucket) {
                    RiderLocation loc = locations.get(riderId);
                    if (loc == null || loc.updatedAt().isBefore(onlineCutoff)) {
                        continue;
                    }
                    double dist = GeoUtils.haversineKm(lat, lng, loc.lat(), loc.lng());
                    if (dist <= radiusKm) {
                        results.add(new NearbyRider(loc, dist));
                    }
                }
            }
        }
        results.sort(Comparator.comparingDouble(NearbyRider::distanceKm));
        return results;
    }

    @Override
    public List<String> evictOfflineOlderThan(Instant cutoff) {
        List<String> offline = new ArrayList<>();
        for (Map.Entry<String, RiderLocation> entry : locations.entrySet()) {
            if (entry.getValue().updatedAt().isBefore(cutoff)) {
                String riderId = entry.getKey();
                if (locations.remove(riderId, entry.getValue())) {
                    Long cell = riderCells.remove(riderId);
                    if (cell != null) {
                        removeFromCell(cell, riderId);
                    }
                    offline.add(riderId);
                }
            }
        }
        return offline;
    }

    @Override
    public long countOnline(Instant onlineCutoff) {
        long count = 0;
        for (RiderLocation loc : locations.values()) {
            if (!loc.updatedAt().isBefore(onlineCutoff)) {
                count++;
            }
        }
        return count;
    }

    private void removeFromCell(long cell, String riderId) {
        Set<String> bucket = grid.get(cell);
        if (bucket != null) {
            bucket.remove(riderId);
            if (bucket.isEmpty()) {
                grid.remove(cell, bucket);
            }
        }
    }

    private long cellKey(double lat, double lng) {
        int latIdx = (int) Math.floor(lat / cellSizeDeg);
        int lngIdx = (int) Math.floor(lng / cellSizeDeg);
        return pack(latIdx, lngIdx);
    }

    private static long pack(int latIdx, int lngIdx) {
        return (((long) latIdx) << 32) | (lngIdx & 0xffffffffL);
    }
}
