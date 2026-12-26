package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Circuit Breaker liviano en memoria por proveedor/cuenta ({@code CHANNEL:clientCode}).
 * Sólo contabiliza fallos transitorios de proveedor ({@code FAILED} con {@code retryable=true}):
 * los errores permanentes del cliente (4xx, plantilla inexistente, destinatario inválido) no
 * abren el circuito.
 */
@Service
public class ProviderCircuitBreaker {

    private static final Logger log = LoggerFactory.getLogger(ProviderCircuitBreaker.class);

    public enum State {
        CLOSED,
        OPEN,
        HALF_OPEN
    }

    private final boolean enabled;
    private final int failureThreshold;
    private final Duration openDuration;
    private final int halfOpenMaxCalls;
    private final Clock clock;
    private final Map<String, Circuit> circuits = new ConcurrentHashMap<>();

    @Autowired
    public ProviderCircuitBreaker(CircuitBreakerProperties properties) {
        this(properties, Clock.systemUTC());
    }

    public ProviderCircuitBreaker(CircuitBreakerProperties properties, Clock clock) {
        this.enabled = properties.enabled();
        this.failureThreshold = Math.max(1, properties.failureThreshold());
        this.openDuration = properties.openDuration() == null ? Duration.ofSeconds(30) : properties.openDuration();
        this.halfOpenMaxCalls = Math.max(1, properties.halfOpenMaxCalls());
        this.clock = clock;
    }

    public static String keyFor(ChannelType channel, NotificationRequest request) {
        String code = request != null && StringUtils.hasText(request.effectiveClientCode())
                ? request.effectiveClientCode().trim().toLowerCase()
                : "default";
        return channel.name() + ":" + code;
    }

    public NotificationResult execute(ChannelType channel, NotificationRequest request, Supplier<NotificationResult> action) {
        if (!enabled) {
            return action.get();
        }
        String key = keyFor(channel, request);
        Circuit circuit = circuits.computeIfAbsent(key, k -> new Circuit());

        if (!circuit.tryAcquire(Instant.now(clock), openDuration, halfOpenMaxCalls)) {
            log.warn("Circuit breaker OPEN for provider '{}': failing fast for recipient={}", key, request.to());
            return NotificationResult.failed(
                    channel,
                    request.to(),
                    "Provider circuit breaker is OPEN for " + key + "; failing fast",
                    true
            );
        }

        try {
            NotificationResult result = action.get();
            if (result.status() == NotificationStatus.SENT) {
                circuit.recordSuccess(key);
            } else if (result.status() == NotificationStatus.FAILED && result.retryable()) {
                circuit.recordFailure(key, Instant.now(clock), failureThreshold);
            } else {
                // SKIPPED o fallo permanente de validación/cliente: libera el permiso HALF_OPEN sin abrir el circuito.
                circuit.releaseHalfOpenWithoutFailure();
            }
            return result;
        } catch (RuntimeException ex) {
            // Excepciones de negocio/acceso (AccessDeniedException, etc.) no cuentan como caída del proveedor.
            circuit.releaseHalfOpenWithoutFailure();
            throw ex;
        }
    }

    public State getState(String key) {
        Circuit circuit = circuits.get(key);
        if (circuit == null) {
            return State.CLOSED;
        }
        return circuit.currentState(Instant.now(clock), openDuration);
    }

    public Map<String, State> snapshot() {
        Instant now = Instant.now(clock);
        Map<String, State> result = new LinkedHashMap<>();
        circuits.forEach((key, circuit) -> result.put(key, circuit.currentState(now, openDuration)));
        return Collections.unmodifiableMap(result);
    }

    public void reset() {
        circuits.clear();
    }

    private static final class Circuit {
        private State state = State.CLOSED;
        private int consecutiveFailures = 0;
        private Instant openedAt;
        private int halfOpenInFlight = 0;

        synchronized boolean tryAcquire(Instant now, Duration openDuration, int halfOpenMaxCalls) {
            if (state == State.OPEN) {
                if (openedAt != null && !Duration.between(openedAt, now).minus(openDuration).isNegative()) {
                    state = State.HALF_OPEN;
                    halfOpenInFlight = 0;
                } else {
                    return false;
                }
            }
            if (state == State.HALF_OPEN) {
                if (halfOpenInFlight >= halfOpenMaxCalls) {
                    return false;
                }
                halfOpenInFlight++;
            }
            return true;
        }

        synchronized void recordSuccess(String key) {
            if (state != State.CLOSED) {
                log.info("Circuit breaker CLOSED for provider '{}' after successful probe", key);
            }
            state = State.CLOSED;
            consecutiveFailures = 0;
            openedAt = null;
            halfOpenInFlight = 0;
        }

        synchronized void recordFailure(String key, Instant now, int failureThreshold) {
            if (state == State.HALF_OPEN) {
                halfOpenInFlight = Math.max(0, halfOpenInFlight - 1);
                state = State.OPEN;
                openedAt = now;
                log.warn("Circuit breaker re-OPENED for provider '{}' after failed HALF_OPEN probe", key);
                return;
            }
            consecutiveFailures++;
            if (consecutiveFailures >= failureThreshold && state == State.CLOSED) {
                state = State.OPEN;
                openedAt = now;
                log.warn("Circuit breaker OPENED for provider '{}' after {} consecutive retryable failure(s)",
                        key, consecutiveFailures);
            }
        }

        synchronized void releaseHalfOpenWithoutFailure() {
            if (state == State.HALF_OPEN) {
                halfOpenInFlight = Math.max(0, halfOpenInFlight - 1);
            }
        }

        synchronized State currentState(Instant now, Duration openDuration) {
            if (state == State.OPEN && openedAt != null
                    && !Duration.between(openedAt, now).minus(openDuration).isNegative()) {
                return State.HALF_OPEN;
            }
            return state;
        }
    }
}
