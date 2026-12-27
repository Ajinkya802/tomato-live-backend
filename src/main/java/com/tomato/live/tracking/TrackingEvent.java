package com.tomato.live.tracking;

import java.time.Instant;
import java.util.Map;

public record TrackingEvent(
        String event,
        String orderId,
        Instant timestamp,
        Map<String, Object> data
) {
    public static TrackingEvent of(String event, String orderId, Map<String, Object> data) {
        return new TrackingEvent(event, orderId, Instant.now(), data);
    }
}
