package com.tomato.live.auth;

import com.tomato.live.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;

@Service
public class JwtService {

    private final SecretKey secretKey;
    private final long expirationSeconds;

    public JwtService(AppProperties properties) {
        String configured = properties.getJwt().getSecret();
        if (configured == null || configured.isBlank()) {
            throw new IllegalStateException("JWT_SECRET must be configured");
        }
        // Derive a stable 256-bit key via SHA-256 so any secret length works safely with HS256
        byte[] keyBytes;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            keyBytes = md.digest(configured.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
        this.secretKey = Keys.hmacShaKeyFor(keyBytes);
        this.expirationSeconds = properties.getJwt().getExpirationSeconds();
    }

    public String generateToken(String userId, String email, Role role) {
        Instant now = Instant.now();
        Instant exp = now.plusSeconds(expirationSeconds);
        return Jwts.builder()
                .subject(userId)
                .claim("email", email)
                .claim("role", role.name())
                .issuedAt(Date.from(now))
                .expiration(Date.from(exp))
                .signWith(secretKey)
                .compact();
    }

    public Optional<AuthenticatedUser> parseToken(String token) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(secretKey)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            String userId = claims.getSubject();
            String email = claims.get("email", String.class);
            String roleStr = claims.get("role", String.class);
            if (userId == null || roleStr == null) {
                return Optional.empty();
            }
            return Optional.of(new AuthenticatedUser(userId, email, Role.valueOf(roleStr)));
        } catch (JwtException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }
}
