package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProviderCircuitBreakerTest {

    private AtomicReference<Instant> now;
    private ProviderCircuitBreaker breaker;

    @BeforeEach
    void setUp() {
        now = new AtomicReference<>(Instant.parse("2026-01-01T10:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        breaker = new ProviderCircuitBreaker(
                new CircuitBreakerProperties(true, 3, Duration.ofSeconds(30), 1),
                clock
        );
    }

    @Test
    void opensAfterConsecutiveRetryableFailuresAndRecoversViaHalfOpen() {
        NotificationRequest req = request("acme");
        AtomicInteger calls = new AtomicInteger();

        for (int i = 0; i < 3; i++) {
            NotificationResult res = breaker.execute(ChannelType.EMAIL, req, () -> {
                calls.incrementAndGet();
                return NotificationResult.failed(ChannelType.EMAIL, req.to(), "smtp timeout");
            });
            assertEquals(NotificationStatus.FAILED, res.status());
        }
        assertEquals(ProviderCircuitBreaker.State.OPEN, breaker.getState("EMAIL:acme"));
        assertEquals(3, calls.get());

        // Fail-fast while OPEN (action not called)
        NotificationResult fastFail = breaker.execute(ChannelType.EMAIL, req, () -> {
            calls.incrementAndGet();
            return NotificationResult.sent(ChannelType.EMAIL, req.to(), "msg");
        });
        assertEquals(NotificationStatus.FAILED, fastFail.status());
        assertTrue(fastFail.retryable());
        assertEquals(3, calls.get());

        // After openDuration, moves to HALF_OPEN and closes on success
        now.set(Instant.parse("2026-01-01T10:00:31Z"));
        assertEquals(ProviderCircuitBreaker.State.HALF_OPEN, breaker.getState("EMAIL:acme"));

        NotificationResult recovered = breaker.execute(ChannelType.EMAIL, req, () -> {
            calls.incrementAndGet();
            return NotificationResult.sent(ChannelType.EMAIL, req.to(), "msg-ok");
        });
        assertEquals(NotificationStatus.SENT, recovered.status());
        assertEquals(4, calls.get());
        assertEquals(ProviderCircuitBreaker.State.CLOSED, breaker.getState("EMAIL:acme"));
    }

    @Test
    void permanentFailuresDoNotOpenCircuit() {
        NotificationRequest req = request("acme");
        for (int i = 0; i < 10; i++) {
            NotificationResult res = breaker.execute(ChannelType.EMAIL, req, () ->
                    NotificationResult.permanentFailure(ChannelType.EMAIL, req.to(), "invalid recipient"));
            assertEquals(NotificationStatus.FAILED, res.status());
        }
        assertEquals(ProviderCircuitBreaker.State.CLOSED, breaker.getState("EMAIL:acme"));
    }

    private static NotificationRequest request(String clientCode) {
        return new NotificationRequest(ChannelType.EMAIL, "a@b.com", "hi", "body", clientCode, Map.of(), null, Map.of(), List.of());
    }
}
