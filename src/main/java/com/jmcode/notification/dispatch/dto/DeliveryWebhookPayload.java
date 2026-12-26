package com.jmcode.notification.dispatch.dto;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.dispatch.entity.NotificationLog;

import java.time.Instant;

/**
 * Payload JSON enviado a los webhooks salientes cuando una notificación encolada
 * alcanza un estado terminal ({@code SENT}, {@code FAILED} o {@code SKIPPED}).
 */
public record DeliveryWebhookPayload(
        String event,
        Long notificationId,
        ChannelType channel,
        NotificationStatus status,
        String recipient,
        String clientCode,
        String providerMessageId,
        String detail,
        int attempts,
        Instant timestamp
) {

    public static final String EVENT_COMPLETED = "notification.completed";

    public static DeliveryWebhookPayload from(NotificationLog entry) {
        return new DeliveryWebhookPayload(
                EVENT_COMPLETED,
                entry.getId(),
                entry.getChannel(),
                entry.getStatus(),
                entry.getRecipient(),
                entry.getClientCode(),
                entry.getProviderMessageId(),
                entry.getDetail(),
                entry.getAttempts(),
                entry.getLastAttemptAt() != null ? entry.getLastAttemptAt() : Instant.now()
        );
    }
}
