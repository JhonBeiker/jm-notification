package com.jmcode.notification.security.service;

import com.jmcode.notification.security.config.RateLimitProperties;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterServiceTest {

    @Test
    void enforcesBurstAndRefillsOverTime() {
        AtomicLong now = new AtomicLong(1_000_000L);
        RateLimitProperties props = new RateLimitProperties(true, 60, 2, 10, 2);
        RateLimiterService limiter = new RateLimiterService(props, now::get);

        RateLimiterService.Decision first = limiter.tryConsumeApi("company:1");
        assertTrue(first.allowed());
        assertEquals(1, first.remaining());

        RateLimiterService.Decision second = limiter.tryConsumeApi("company:1");
        assertTrue(second.allowed());
        assertEquals(0, second.remaining());

        RateLimiterService.Decision third = limiter.tryConsumeApi("company:1");
        assertFalse(third.allowed());
        assertTrue(third.retryAfterSeconds() >= 1);

        // 60 rpm = 1 token/sec -> advancing 1s restores 1 token
        now.addAndGet(TimeUnit.SECONDS.toNanos(1));
        RateLimiterService.Decision afterRefill = limiter.tryConsumeApi("company:1");
        assertTrue(afterRefill.allowed());
    }

    @Test
    void isolatesBucketsByKey() {
        AtomicLong now = new AtomicLong(1_000_000L);
        RateLimitProperties props = new RateLimitProperties(true, 60, 1, 10, 1);
        RateLimiterService limiter = new RateLimiterService(props, now::get);

        assertTrue(limiter.tryConsumeApi("company:1").allowed());
        assertFalse(limiter.tryConsumeApi("company:1").allowed());
        assertTrue(limiter.tryConsumeApi("company:2").allowed());
    }

    @Test
    void allowsEverythingWhenDisabled() {
        RateLimitProperties props = new RateLimitProperties(false, 1, 1, 1, 1);
        RateLimiterService limiter = new RateLimiterService(props);

        for (int i = 0; i < 10; i++) {
            assertTrue(limiter.tryConsumeApi("company:1").allowed());
            assertTrue(limiter.tryConsumeLogin("127.0.0.1").allowed());
        }
    }
}
