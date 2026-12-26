package com.jmcode.notification.channel;

import java.time.Instant;

public record NotificationResult(
        ChannelType channel,
        NotificationStatus status,
        String to,
        String providerMessageId,
        String detail,
        Instant timestamp,
        boolean retryable
) {

    /** Constructor de compatibilidad: un {@code FAILED} sin especificar se asume reintentable. */
    public NotificationResult(
            ChannelType channel,
            NotificationStatus status,
            String to,
            String providerMessageId,
            String detail,
            Instant timestamp
    ) {
        this(channel, status, to, providerMessageId, detail, timestamp, status == NotificationStatus.FAILED);
    }

    public static NotificationResult queued(ChannelType channel, String to) {
        return new NotificationResult(channel, NotificationStatus.QUEUED, to, null, "Queued for delivery", Instant.now(), false);
    }

    public static NotificationResult sent(ChannelType channel, String to, String providerMessageId) {
        return new NotificationResult(channel, NotificationStatus.SENT, to, providerMessageId, "OK", Instant.now(), false);
    }

    /** Fallo transitorio/reintentable (timeouts, 5xx, errores de red). */
    public static NotificationResult failed(ChannelType channel, String to, String detail) {
        return new NotificationResult(channel, NotificationStatus.FAILED, to, null, detail, Instant.now(), true);
    }

    /** Fallo explícitamente clasificado como reintentable o permanente. */
    public static NotificationResult failed(ChannelType channel, String to, String detail, boolean retryable) {
        return new NotificationResult(channel, NotificationStatus.FAILED, to, null, detail, Instant.now(), retryable);
    }

    /** Fallo permanente (validación, destinatario inválido, plantilla inexistente, 4xx del proveedor). */
    public static NotificationResult permanentFailure(ChannelType channel, String to, String detail) {
        return new NotificationResult(channel, NotificationStatus.FAILED, to, null, detail, Instant.now(), false);
    }

    public static NotificationResult skipped(ChannelType channel, String to, String detail) {
        return new NotificationResult(channel, NotificationStatus.SKIPPED, to, null, detail, Instant.now(), false);
    }
}
