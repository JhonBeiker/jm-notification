package com.jmcode.notification.security.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * Configuración CORS parametrizable por entorno ({@code ALLOWED_ORIGINS}).
 * Por defecto {@code allowedOrigins} está vacío para no abrir {@code *} accidentalmente.
 */
@ConfigurationProperties(prefix = "notification.cors")
public record CorsProperties(
        @DefaultValue List<String> allowedOrigins,
        @DefaultValue({"GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"}) List<String> allowedMethods,
        @DefaultValue({
                "Authorization", "Content-Type", "Accept", "Origin",
                "X-Api-Key", "X-Mcp-Key", "Idempotency-Key", "X-Request-Id",
                "X-Sync-Token", "Mcp-Session-Id"
        }) List<String> allowedHeaders,
        @DefaultValue({"X-Request-Id", "Mcp-Session-Id", "Content-Disposition"}) List<String> exposedHeaders,
        @DefaultValue("true") boolean allowCredentials,
        @DefaultValue("1h") Duration maxAge
) {

    public List<String> normalizedAllowedOrigins() {
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            return List.of();
        }
        return allowedOrigins.stream()
                .filter(origin -> origin != null && !origin.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }
}
