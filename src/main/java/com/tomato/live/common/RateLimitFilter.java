package com.tomato.live.common;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomato.live.config.AppProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bonus: Fixed-window per-client rate limiter with higher burst budget for location pings.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    private final AppProperties properties;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!properties.getRateLimit().isEnabled()) {
            return true;
        }
        String path = request.getRequestURI();
        return path.startsWith("/docs")
                || path.startsWith("/swagger-ui")
                || path.startsWith("/v3/api-docs")
                || path.startsWith("/actuator")
                || path.equals("/api/payments/webhook")
                || path.equals("/api/eval/actors")
                || path.equals("/")
                || path.equals("/index.html");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean isLocationPing = path.matches("/api/riders/[^/]+/location");
        int limit = isLocationPing
                ? properties.getRateLimit().getLocationRpm()
                : properties.getRateLimit().getDefaultRpm();

        String clientKey = resolveClientKey(request) + (isLocationPing ? ":loc" : ":api");
        long nowMinute = System.currentTimeMillis() / 60_000L;

        Bucket bucket = buckets.compute(clientKey, (k, existing) -> {
            if (existing == null || existing.windowMinute.get() != nowMinute) {
                return new Bucket(nowMinute, 1);
            }
            existing.count.incrementAndGet();
            return existing;
        });

        int remaining = Math.max(0, limit - bucket.count.get());
        response.setHeader("X-RateLimit-Limit", String.valueOf(limit));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

        if (bucket.count.get() > limit) {
            long retryAfter = Math.max(1, 60 - ((System.currentTimeMillis() / 1000L) % 60));
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(),
                    ErrorResponse.of("RATE_LIMIT_EXCEEDED",
                            "Too many requests. Retry after " + retryAfter + "s.", path));
            return;
        }

        // Opportunistic cleanup to keep memory bounded
        if (buckets.size() > 10_000) {
            buckets.entrySet().removeIf(e -> e.getValue().windowMinute.get() < nowMinute - 1);
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientKey(HttpServletRequest request) {
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ") && auth.length() > 20) {
            return "tok:" + auth.substring(auth.length() - 16);
        }
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return "ip:" + forwarded.split(",")[0].trim();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private static final class Bucket {
        final AtomicLong windowMinute;
        final AtomicInteger count;

        Bucket(long minute, int initial) {
            this.windowMinute = new AtomicLong(minute);
            this.count = new AtomicInteger(initial);
        }
    }
}
