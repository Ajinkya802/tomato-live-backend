package com.tomato.live.dispatch;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dispatch_offers", indexes = {
        @Index(name = "idx_offers_rider_status", columnList = "rider_id, status, expires_at"),
        @Index(name = "idx_offers_order_status", columnList = "order_id, status"),
        @Index(name = "idx_offers_expiry", columnList = "status, expires_at")
})
public class DispatchOffer {

    @Id
    @Column(length = 64)
    private String id;

    @Column(name = "order_id", nullable = false, length = 64)
    private String orderId;

    @Column(name = "rider_id", nullable = false, length = 64)
    private String riderId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OfferStatus status = OfferStatus.PENDING;

    @Column(name = "distance_km", nullable = false)
    private double distanceKm;

    @Column(name = "surge_multiplier", nullable = false)
    private double surgeMultiplier = 1.0;

    @Column(nullable = false)
    private boolean batched = false;

    @Column(name = "attempt_number", nullable = false)
    private int attemptNumber;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "responded_at")
    private Instant respondedAt;

    @Version
    private long version;

    public DispatchOffer() {}

    public DispatchOffer(String orderId, String riderId, double distanceKm,
                         double surgeMultiplier, boolean batched, int attemptNumber, Instant expiresAt) {
        this.id = "off_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        this.orderId = orderId;
        this.riderId = riderId;
        this.status = OfferStatus.PENDING;
        this.distanceKm = distanceKm;
        this.surgeMultiplier = surgeMultiplier;
        this.batched = batched;
        this.attemptNumber = attemptNumber;
        this.createdAt = Instant.now();
        this.expiresAt = expiresAt;
    }

    public boolean isExpiredAt(Instant now) {
        return !expiresAt.isAfter(now);
    }

    public String getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getRiderId() { return riderId; }
    public OfferStatus getStatus() { return status; }
    public void setStatus(OfferStatus status) { this.status = status; }
    public double getDistanceKm() { return distanceKm; }
    public double getSurgeMultiplier() { return surgeMultiplier; }
    public boolean isBatched() { return batched; }
    public int getAttemptNumber() { return attemptNumber; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRespondedAt() { return respondedAt; }
    public void setRespondedAt(Instant respondedAt) { this.respondedAt = respondedAt; }
    public long getVersion() { return version; }
}
