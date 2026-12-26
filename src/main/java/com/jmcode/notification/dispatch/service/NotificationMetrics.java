package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.repository.NotificationLogRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Métricas Micrometer de negocio para el motor de notificaciones: entregas por canal/estado/modo,
 * latencia por canal, reintentos y tamaño de la cola persistente.
 */
@Service
public class NotificationMetrics {

    public static final String DELIVERIES_METRIC = "notification.deliveries";
    public static final String DELIVERY_DURATION_METRIC = "notification.delivery.duration";
    public static final String RETRIES_METRIC = "notification.queue.retries";
    public static final String QUEUE_SIZE_METRIC = "notification.queue.size";

    private static final Duration GAUGE_CACHE_TTL = Duration.ofSeconds(5);

    private final MeterRegistry registry;
    private final NotificationLogRepository repository;
    private final AtomicReference<CachedQueueCounts> cachedCounts =
            new AtomicReference<>(new CachedQueueCounts(0L, 0L, Instant.EPOCH));

    public NotificationMetrics(MeterRegistry registry, NotificationLogRepository repository) {
        this.registry = registry;
        this.repository = repository;

        Gauge.builder(QUEUE_SIZE_METRIC, this, m -> m.currentCounts().queued())
                .description("Number of notifications currently waiting in QUEUED state")
                .tag("status", NotificationStatus.QUEUED.name())
                .register(registry);
        Gauge.builder(QUEUE_SIZE_METRIC, this, m -> m.currentCounts().processing())
                .description("Number of notifications currently in PROCESSING state")
                .tag("status", NotificationStatus.PROCESSING.name())
                .register(registry);
    }

    public void recordDelivery(ChannelType channel, NotificationStatus status, String mode, Duration duration) {
        Counter.builder(DELIVERIES_METRIC)
                .description("Total notification delivery attempts by channel, status and mode")
                .tag("channel", channel.name())
                .tag("status", status.name())
                .tag("mode", mode)
                .register(registry)
                .increment();
        if (duration != null && !duration.isNegative()) {
            Timer.builder(DELIVERY_DURATION_METRIC)
                    .description("Notification channel delivery latency")
                    .tag("channel", channel.name())
                    .tag("status", status.name())
                    .register(registry)
                    .record(duration);
        }
    }

    public void recordRetry(ChannelType channel) {
        Counter.builder(RETRIES_METRIC)
                .description("Total notification retries scheduled by the queue worker")
                .tag("channel", channel.name())
                .register(registry)
                .increment();
    }

    private CachedQueueCounts currentCounts() {
        Instant now = Instant.now();
        CachedQueueCounts snapshot = cachedCounts.get();
        if (Duration.between(snapshot.sampledAt(), now).compareTo(GAUGE_CACHE_TTL) < 0) {
            return snapshot;
        }
        try {
            long queued = repository.countByStatus(NotificationStatus.QUEUED);
            long processing = repository.countByStatus(NotificationStatus.PROCESSING);
            CachedQueueCounts refreshed = new CachedQueueCounts(queued, processing, now);
            cachedCounts.set(refreshed);
            return refreshed;
        } catch (RuntimeException ex) {
            return snapshot;
        }
    }

    private record CachedQueueCounts(long queued, long processing, Instant sampledAt) {
    }
}
