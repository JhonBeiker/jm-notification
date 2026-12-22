package com.jmcode.notification.security.service;

import com.jmcode.notification.security.config.RateLimitProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * Rate limiter en memoria basado en token bucket por clave (empresa/API Key o IP de login).
 * Evita abuso y fuerza bruta sin dependencias externas; cuando el mapa supera el umbral de
 * claves inactivas limpia las entradas antiguas para acotar el uso de memoria.
 */
@Service
public class RateLimiterService {

    private static final int MAX_TRACKED_BUCKETS = 10_000;
    private static final long STALE_BUCKET_NANOS = TimeUnit.MINUTES.toNanos(15);
    private static final long NANOS_PER_MINUTE = TimeUnit.MINUTES.toNanos(1);

    private final RateLimitProperties properties;
    private final LongSupplier nanoClock;
    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    @Autowired
    public RateLimiterService(RateLimitProperties properties) {
        this(properties, System::nanoTime);
    }

    RateLimiterService(RateLimitProperties properties, LongSupplier nanoClock) {
        this.properties = properties;
        this.nanoClock = nanoClock;
    }

    public boolean isEnabled() {
        return properties.enabled();
    }

    public Decision tryConsumeApi(String key) {
        return tryConsume("api:" + key, properties.apiBurst(), properties.apiRequestsPerMinute());
    }

    public Decision tryConsumeLogin(String key) {
        return tryConsume("login:" + key, properties.loginBurst(), properties.loginAttemptsPerMinute());
    }

    public Decision tryConsumeMcp(String key, int burst, int requestsPerMinute) {
        return tryConsume("mcp:" + key, burst, requestsPerMinute);
    }

    private Decision tryConsume(String bucketKey, int burst, int requestsPerMinute) {
        if (!properties.enabled() || requestsPerMinute <= 0) {
            return Decision.allowed(Long.MAX_VALUE);
        }
        int effectiveBurst = Math.max(1, burst);
        long now = nanoClock.getAsLong();

        if (buckets.size() > MAX_TRACKED_BUCKETS) {
            evictStale(now);
        }

        TokenBucket bucket = buckets.computeIfAbsent(
                bucketKey,
                ignored -> new TokenBucket(effectiveBurst, requestsPerMinute, now)
        );
        return bucket.tryConsume(now);
    }

    private void evictStale(long now) {
        buckets.entrySet().removeIf(entry -> (now - entry.getValue().lastAccessNanos()) > STALE_BUCKET_NANOS);
    }

    public record Decision(boolean allowed, long remaining, long retryAfterSeconds) {
        static Decision allowed(long remaining) {
            return new Decision(true, Math.max(0L, remaining), 0L);
        }

        static Decision rejected(long retryAfterSeconds) {
            return new Decision(false, 0L, Math.max(1L, retryAfterSeconds));
        }
    }

    private static final class TokenBucket {
        private final double capacity;
        private final double tokensPerNano;
        private double tokens;
        private long lastRefillNanos;
        private volatile long lastAccessNanos;

        TokenBucket(int capacity, int requestsPerMinute, long nowNanos) {
            this.capacity = capacity;
            this.tokensPerNano = (double) requestsPerMinute / (double) NANOS_PER_MINUTE;
            this.tokens = capacity;
            this.lastRefillNanos = nowNanos;
            this.lastAccessNanos = nowNanos;
        }

        long lastAccessNanos() {
            return lastAccessNanos;
        }

        synchronized Decision tryConsume(long nowNanos) {
            lastAccessNanos = nowNanos;
            long elapsed = Math.max(0L, nowNanos - lastRefillNanos);
            if (elapsed > 0L) {
                tokens = Math.min(capacity, tokens + elapsed * tokensPerNano);
                lastRefillNanos = nowNanos;
            }
            if (tokens >= 1.0) {
                tokens -= 1.0;
                return Decision.allowed((long) Math.floor(tokens));
            }
            double missingTokens = 1.0 - tokens;
            double nanosUntilNext = missingTokens / tokensPerNano;
            long retryAfterSeconds = (long) Math.ceil(nanosUntilNext / 1_000_000_000.0);
            return Decision.rejected(retryAfterSeconds);
        }
    }
}
