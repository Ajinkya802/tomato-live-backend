package com.tomato.live.dispatch;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "rider_profiles", indexes = {
        @Index(name = "idx_rider_online", columnList = "online, active_orders")
})
public class RiderProfile {

    @Id
    @Column(name = "rider_id", length = 64)
    private String riderId;

    @Column(nullable = false)
    private int capacity = 2;

    @Column(name = "active_orders", nullable = false)
    private int activeOrders = 0;

    @Column(nullable = false)
    private boolean online = false;

    @Column(name = "last_ping_at")
    private Instant lastPingAt;

    @Column(name = "last_lat")
    private Double lastLat;

    @Column(name = "last_lng")
    private Double lastLng;

    @Version
    private long version;

    public RiderProfile() {}

    public RiderProfile(String riderId, int capacity) {
        this.riderId = riderId;
        this.capacity = Math.max(1, capacity);
        this.activeOrders = 0;
        this.online = false;
    }

    public boolean hasCapacity() {
        return activeOrders < capacity;
    }

    public String getRiderId() { return riderId; }
    public int getCapacity() { return capacity; }
    public void setCapacity(int capacity) { this.capacity = Math.max(1, capacity); }
    public int getActiveOrders() { return activeOrders; }
    public void setActiveOrders(int activeOrders) { this.activeOrders = Math.max(0, activeOrders); }
    public boolean isOnline() { return online; }
    public void setOnline(boolean online) { this.online = online; }
    public Instant getLastPingAt() { return lastPingAt; }
    public void setLastPingAt(Instant lastPingAt) { this.lastPingAt = lastPingAt; }
    public Double getLastLat() { return lastLat; }
    public void setLastLat(Double lastLat) { this.lastLat = lastLat; }
    public Double getLastLng() { return lastLng; }
    public void setLastLng(Double lastLng) { this.lastLng = lastLng; }
    public long getVersion() { return version; }
}
