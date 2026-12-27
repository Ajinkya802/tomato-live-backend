package com.tomato.live.auth;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "users", indexes = {
        @Index(name = "idx_users_email", columnList = "email", unique = true),
        @Index(name = "idx_users_role", columnList = "role")
})
public class User {

    @Id
    @Column(length = 64)
    private String id;

    @Column(nullable = false, unique = true, length = 160)
    private String email;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "password_hash", nullable = false, length = 120)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role;

    @Column(name = "default_lat")
    private Double defaultLat;

    @Column(name = "default_lng")
    private Double defaultLng;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    public User() {}

    public User(String id, String email, String name, String passwordHash, Role role, Double defaultLat, Double defaultLng) {
        this.id = id != null ? id : UUID.randomUUID().toString();
        this.email = email.toLowerCase();
        this.name = name;
        this.passwordHash = passwordHash;
        this.role = role;
        this.defaultLat = defaultLat;
        this.defaultLng = defaultLng;
        this.createdAt = Instant.now();
    }

    public String getId() { return id; }
    public String getEmail() { return email; }
    public String getName() { return name; }
    public String getPasswordHash() { return passwordHash; }
    public Role getRole() { return role; }
    public Double getDefaultLat() { return defaultLat; }
    public Double getDefaultLng() { return defaultLng; }
    public Instant getCreatedAt() { return createdAt; }
}
