package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.health.contributor.Status;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * HealthIndicator personalizado para la cola de notificaciones y el estado de los
 * circuit breakers de proveedores. Reporta {@code DEGRADED} (HTTP 200 por defecto) si
 * existen trabajos atascados en {@code PROCESSING} o circuitos abiertos.
 */
@Component("notificationQueue")
@RequiredArgsConstructor
public class NotificationQueueHealthIndicator implements HealthIndicator {

    public static final Status DEGRADED = new Status("DEGRADED");

    private final NotificationLogRepository repository;
    private final NotificationProperties properties;
    private final ProviderCircuitBreaker circuitBreaker;

    @Override
    public Health health() {
        long queued = repository.countByStatus(NotificationStatus.QUEUED);
        long processing = repository.countByStatus(NotificationStatus.PROCESSING);
        Instant staleCutoff = Instant.now().minus(properties.queue().processingTimeout());
        long staleProcessing = repository.countByStatusAndLastAttemptAtBefore(NotificationStatus.PROCESSING, staleCutoff);

        List<String> openCircuits = circuitBreaker.snapshot().entrySet().stream()
                .filter(e -> e.getValue() == ProviderCircuitBreaker.State.OPEN)
                .map(Map.Entry::getKey)
                .toList();

        boolean degraded = staleProcessing > 0 || !openCircuits.isEmpty();
        Health.Builder builder = degraded ? Health.status(DEGRADED) : Health.up();
        return builder
                .withDetail("workerEnabled", properties.queue().workerEnabled())
                .withDetail("queued", queued)
                .withDetail("processing", processing)
                .withDetail("staleProcessing", staleProcessing)
                .withDetail("openCircuits", openCircuits)
                .build();
    }
}
