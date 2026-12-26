package com.jmcode.notification.dispatch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuración de webhooks salientes (callbacks de entrega) al completarse envíos asíncronos.
 */
@ConfigurationProperties(prefix = "notification.webhook")
public record WebhookProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("3s") Duration connectTimeout,
        @DefaultValue("5s") Duration readTimeout,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("1s") Duration retryDelay,
        /** Sólo habilitar en tests locales con MockServer/HttpServer en 127.0.0.1; siempre false en producción. */
        @DefaultValue("false") boolean allowPrivateAddresses
) {
}
