package com.tomato.live.dispatch;

import java.time.Instant;

public record DispatchTask(String orderId, String reason, Instant enqueuedAt) {
    public static DispatchTask of(String orderId, String reason) {
        return new DispatchTask(orderId, reason, Instant.now());
    }
}
