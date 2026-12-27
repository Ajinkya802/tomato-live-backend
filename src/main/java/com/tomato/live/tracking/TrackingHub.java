package com.tomato.live.tracking;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-process realtime SSE gateway managing per-order subscriber streams and heartbeats.
 */
@Component
public class TrackingHub {

    private static final Logger log = LoggerFactory.getLogger(TrackingHub.class);
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L; // 30 minutes

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> subscribers = new ConcurrentHashMap<>();

    public SseEmitter subscribe(String orderId, TrackingEvent initialSnapshot) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        subscribers.computeIfAbsent(orderId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        emitter.onCompletion(() -> remove(orderId, emitter));
        emitter.onTimeout(() -> remove(orderId, emitter));
        emitter.onError(ex -> remove(orderId, emitter));

        if (initialSnapshot != null) {
            try {
                emitter.send(SseEmitter.event()
                        .name(initialSnapshot.event())
                        .data(initialSnapshot));
            } catch (IOException ex) {
                remove(orderId, emitter);
            }
        }
        return emitter;
    }

    public void publish(String orderId, String eventName, Map<String, Object> payload) {
        CopyOnWriteArrayList<SseEmitter> list = subscribers.get(orderId);
        if (list == null || list.isEmpty()) {
            return;
        }
        TrackingEvent event = TrackingEvent.of(eventName, orderId, payload);
        List<SseEmitter> dead = new ArrayList<>();
        for (SseEmitter emitter : list) {
            try {
                emitter.send(SseEmitter.event()
                        .name(eventName)
                        .data(event));
            } catch (Exception ex) {
                dead.add(emitter);
            }
        }
        if (!dead.isEmpty()) {
            dead.forEach(e -> remove(orderId, e));
        }
    }

    @Scheduled(fixedDelay = 15_000)
    public void sendHeartbeats() {
        if (subscribers.isEmpty()) return;
        Map<String, Object> ping = Map.of("ts", Instant.now().toString());
        for (String orderId : subscribers.keySet()) {
            publish(orderId, "heartbeat", ping);
        }
    }

    public int subscriberCount() {
        return subscribers.values().stream().mapToInt(List::size).sum();
    }

    private void remove(String orderId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = subscribers.get(orderId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                subscribers.remove(orderId, list);
            }
        }
        try {
            emitter.complete();
        } catch (Exception ignored) {
            log.trace("Ignoring emitter complete error for order {}", orderId);
        }
    }
}
