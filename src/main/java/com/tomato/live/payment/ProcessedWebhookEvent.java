package com.tomato.live.payment;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "processed_webhook_events", indexes = {
        @Index(name = "idx_webhook_order", columnList = "order_id")
})
public class ProcessedWebhookEvent {

    @Id
    @Column(name = "event_id", length = 128)
    private String eventId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "order_id", nullable = false, length = 64)
    private String orderId;

    @Column(name = "payload_hash", nullable = false, length = 64)
    private String payloadHash;

    @Column(name = "processed_at", nullable = false, updatable = false)
    private Instant processedAt;

    public ProcessedWebhookEvent() {}

    public ProcessedWebhookEvent(String eventId, String eventType, String orderId, String payloadHash) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.orderId = orderId;
        this.payloadHash = payloadHash;
        this.processedAt = Instant.now();
    }

    public String getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getOrderId() { return orderId; }
    public String getPayloadHash() { return payloadHash; }
    public Instant getProcessedAt() { return processedAt; }
}
