package com.tomato.live.order;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "order_events", indexes = {
        @Index(name = "idx_order_events_order", columnList = "order_id, created_at")
})
public class OrderEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 64)
    private String orderId;

    @Column(name = "event_type", nullable = false, length = 48)
    private String eventType;

    @Column(name = "from_status", length = 20)
    private String fromStatus;

    @Column(name = "to_status", length = 20)
    private String toStatus;

    @Column(name = "actor_id", length = 64)
    private String actorId;

    @Column(name = "actor_role", length = 24)
    private String actorRole;

    @Column(name = "note", length = 500)
    private String note;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public OrderEvent() {}

    public OrderEvent(String orderId, String eventType, String fromStatus, String toStatus,
                      String actorId, String actorRole, String note) {
        this.orderId = orderId;
        this.eventType = eventType;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.actorId = actorId;
        this.actorRole = actorRole;
        this.note = note;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getEventType() { return eventType; }
    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public String getActorId() { return actorId; }
    public String getActorRole() { return actorRole; }
    public String getNote() { return note; }
    public Instant getCreatedAt() { return createdAt; }
}
