package com.tomato.live.location;

import com.tomato.live.config.AppProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.geo.*;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Distributed Redis GEO location store enabled when REDIS_ENABLED=true.
 * Uses GEOADD / GEOSEARCH with per-rider heartbeat TTL keys for automatic offline expiry.
 */
@Component
@ConditionalOnProperty(name = "app.redis.enabled", havingValue = "true")
public class RedisGeoLocationStore implements LocationStore {

    private static final String GEO_KEY = "tomato:riders:geo";
    private static final String META_PREFIX = "tomato:rider:meta:";
    private static final String INDEX_KEY = "tomato:riders:active";

    private final StringRedisTemplate redis;
    private final Duration offlineTtl;

    public RedisGeoLocationStore(StringRedisTemplate redis, AppProperties properties) {
        this.redis = redis;
        this.offlineTtl = Duration.ofSeconds(Math.max(60, properties.getLocation().getOfflineThresholdSeconds() + 30));
    }

    @Override
    public void upsert(RiderLocation location) {
        String id = location.riderId();
        redis.opsForGeo().add(GEO_KEY, new Point(location.lng(), location.lat()), id);
        redis.opsForSet().add(INDEX_KEY, id);
        String meta = location.lat() + "," + location.lng() + ","
                + (location.heading() == null ? "" : location.heading()) + ","
                + (location.speedKmh() == null ? "" : location.speedKmh()) + ","
                + location.updatedAt().toEpochMilli();
        redis.opsForValue().set(META_PREFIX + id, meta, offlineTtl);
    }

    @Override
    public Optional<RiderLocation> get(String riderId) {
        String raw = redis.opsForValue().get(META_PREFIX + riderId);
        if (raw == null) return Optional.empty();
        return parseMeta(riderId, raw);
    }

    @Override
    public List<NearbyRider> findNearby(double lat, double lng, double radiusKm, Instant onlineCutoff) {
        Circle area = new Circle(new Point(lng, lat), new Distance(radiusKm, Metrics.KILOMETERS));
        RedisGeoCommands.GeoRadiusCommandArgs args = RedisGeoCommands.GeoRadiusCommandArgs.newGeoRadiusArgs()
                .includeDistance()
                .includeCoordinates()
                .sortAscending();
        GeoResults<RedisGeoCommands.GeoLocation<String>> results = redis.opsForGeo().radius(GEO_KEY, area, args);
        if (results == null) return List.of();

        List<NearbyRider> out = new ArrayList<>();
        for (GeoResult<RedisGeoCommands.GeoLocation<String>> r : results) {
            String riderId = r.getContent().getName();
            Optional<RiderLocation> meta = get(riderId);
            if (meta.isEmpty() || meta.get().updatedAt().isBefore(onlineCutoff)) {
                continue;
            }
            double distKm = r.getDistance() != null ? r.getDistance().getValue() : 0.0;
            out.add(new NearbyRider(meta.get(), distKm));
        }
        return out;
    }

    @Override
    public List<String> evictOfflineOlderThan(Instant cutoff) {
        Set<String> members = redis.opsForSet().members(INDEX_KEY);
        if (members == null || members.isEmpty()) return List.of();
        List<String> offline = new ArrayList<>();
        for (String id : members) {
            Optional<RiderLocation> loc = get(id);
            if (loc.isEmpty() || loc.get().updatedAt().isBefore(cutoff)) {
                redis.opsForGeo().remove(GEO_KEY, id);
                redis.opsForSet().remove(INDEX_KEY, id);
                redis.delete(META_PREFIX + id);
                offline.add(id);
            }
        }
        return offline;
    }

    @Override
    public long countOnline(Instant onlineCutoff) {
        Set<String> members = redis.opsForSet().members(INDEX_KEY);
        if (members == null || members.isEmpty()) return 0;
        long count = 0;
        for (String id : members) {
            Optional<RiderLocation> loc = get(id);
            if (loc.isPresent() && !loc.get().updatedAt().isBefore(onlineCutoff)) {
                count++;
            }
        }
        return count;
    }

    private Optional<RiderLocation> parseMeta(String riderId, String raw) {
        try {
            String[] p = raw.split(",", -1);
            double lat = Double.parseDouble(p[0]);
            double lng = Double.parseDouble(p[1]);
            Double heading = p[2].isEmpty() ? null : Double.parseDouble(p[2]);
            Double speed = p[3].isEmpty() ? null : Double.parseDouble(p[3]);
            Instant updatedAt = Instant.ofEpochMilli(Long.parseLong(p[4]));
            return Optional.of(new RiderLocation(riderId, lat, lng, heading, speed, updatedAt));
        } catch (Exception ex) {
            return Optional.empty();
        }
    }
}
