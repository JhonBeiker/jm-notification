package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationChannel;
import com.jmcode.notification.channel.NotificationRequest;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.common.exception.ChannelNotFoundException;
import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.exception.NotificationSendException;
import com.jmcode.notification.dispatch.dto.BulkNotificationRequestDto;
import com.jmcode.notification.dispatch.dto.NotificationRequestDto;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.dispatch.config.CircuitBreakerProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Enruta cada petición al {@link NotificationChannel} que declara soportar su
 * {@link ChannelType}. Los canales se descubren por inyección: añadir un canal nuevo
 * sólo requiere un {@code @Component} que implemente la interfaz.
 */
@Service
public class NotificationService {

    private final Map<ChannelType, NotificationChannel> channels;
    private final NotificationLogService notificationLogService;
    private final ProviderCircuitBreaker circuitBreaker;
    private final NotificationMetrics metrics;

    public NotificationService(List<NotificationChannel> channelList, NotificationLogService notificationLogService) {
        this(channelList, notificationLogService,
                new ProviderCircuitBreaker(new CircuitBreakerProperties(false, Duration.ofSeconds(30) != null ? 5 : 5, Duration.ofSeconds(30), 1)),
                null);
    }

    @Autowired
    public NotificationService(
            List<NotificationChannel> channelList,
            NotificationLogService notificationLogService,
            ProviderCircuitBreaker circuitBreaker,
            NotificationMetrics metrics
    ) {
        Map<ChannelType, NotificationChannel> byType = new EnumMap<>(ChannelType.class);
        for (NotificationChannel channel : channelList) {
            NotificationChannel previous = byType.put(channel.supports(), channel);
            if (previous != null) {
                throw new IllegalStateException("Duplicate NotificationChannel for %s: %s and %s"
                        .formatted(channel.supports(), previous.getClass().getName(), channel.getClass().getName()));
            }
        }
        this.channels = Map.copyOf(byType);
        this.notificationLogService = notificationLogService;
        this.circuitBreaker = circuitBreaker;
        this.metrics = metrics;
    }

    /**
     * Envía una notificación. Un resultado {@code FAILED} se propaga como excepción para
     * que el cliente reciba 502; {@code SKIPPED} (canal deshabilitado) se devuelve tal cual.
     */
    public NotificationResult send(NotificationRequestDto dto) {
        return send(dto, null);
    }

    /**
     * Envía una notificación soportando {@code Idempotency-Key} opcional. Si ya existe un envío
     * registrado para la misma empresa y clave, devuelve su resultado sin reenviar al proveedor
     * (o lanza {@code 409 Conflict} si el envío original sigue en curso).
     */
    public NotificationResult send(NotificationRequestDto dto, String rawIdempotencyKey) {
        NotificationChannel channel = resolve(dto.channel());
        NotificationRequest request = dto.toDomain();
        String idempotencyKey = NotificationLogService.normalizeIdempotencyKey(rawIdempotencyKey);

        if (idempotencyKey == null) {
            long startedNanos = System.nanoTime();
            NotificationResult result = circuitBreaker.execute(channel.supports(), request, () -> channel.send(request));
            recordSyncMetrics(channel.supports(), result.status(), startedNanos);
            notificationLogService.record(request, result);
            if (result.status() == NotificationStatus.FAILED) {
                throw new NotificationSendException(result);
            }
            return result;
        }

        NotificationLogService.IdempotencyReservation reservation =
                notificationLogService.reserveIdempotencyKey(request, idempotencyKey);
        if (!reservation.created()) {
            return replayExisting(reservation.log());
        }

        NotificationResult result;
        long startedNanos = System.nanoTime();
        try {
            result = circuitBreaker.execute(channel.supports(), request, () -> channel.send(request));
        } catch (RuntimeException ex) {
            notificationLogService.releaseReserved(reservation.log().getId());
            throw ex;
        }
        recordSyncMetrics(channel.supports(), result.status(), startedNanos);

        notificationLogService.completeReserved(reservation.log().getId(), request, result);
        if (result.status() == NotificationStatus.FAILED) {
            throw new NotificationSendException(result);
        }
        return result;
    }

    private static NotificationResult replayExisting(NotificationLog existing) {
        if (existing.getStatus() == NotificationStatus.PROCESSING) {
            throw new ConflictException("A request with this Idempotency-Key is already in progress");
        }
        NotificationResult replayed = new NotificationResult(
                existing.getChannel(),
                existing.getStatus(),
                existing.getRecipient(),
                existing.getProviderMessageId(),
                existing.getDetail(),
                existing.getLastAttemptAt() != null ? existing.getLastAttemptAt() : existing.getCreatedAt()
        );
        if (existing.getStatus() == NotificationStatus.FAILED) {
            throw new NotificationSendException(replayed);
        }
        return replayed;
    }

    /** El envío masivo nunca aborta: cada elemento devuelve su propio estado. */
    public List<NotificationResult> sendBulk(BulkNotificationRequestDto dto) {
        return dto.notifications().stream().map(this::sendSafe).toList();
    }

    public Map<ChannelType, Boolean> channelStatus() {
        Map<ChannelType, Boolean> status = new EnumMap<>(ChannelType.class);
        for (ChannelType type : ChannelType.values()) {
            NotificationChannel channel = channels.get(type);
            status.put(type, channel != null && channel.isEnabled());
        }
        return status;
    }

    private NotificationResult sendSafe(NotificationRequestDto dto) {
        try {
            return send(dto);
        } catch (NotificationSendException ex) {
            return ex.getResult();
        } catch (ChannelNotFoundException ex) {
            return NotificationResult.failed(dto.channel(), dto.to(), ex.getMessage());
        } catch (AccessDeniedException ex) {
            // En un envío suelto esto sale como 403; dentro del lote es un elemento fallido
            // más, para no tumbar el resto por un clientCode que no es de esta API Key.
            return NotificationResult.failed(dto.channel(), dto.to(), ex.getMessage());
        }
    }

    private void recordSyncMetrics(ChannelType channel, NotificationStatus status, long startedNanos) {
        if (metrics != null) {
            metrics.recordDelivery(channel, status, "sync", Duration.ofNanos(System.nanoTime() - startedNanos));
        }
    }

    private NotificationChannel resolve(ChannelType type) {
        NotificationChannel channel = channels.get(type);
        if (channel == null) {
            throw new ChannelNotFoundException(type);
        }
        return channel;
    }
}
