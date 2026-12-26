package com.jmcode.notification.dispatch.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuración del Circuit Breaker por proveedor/cuenta para fallar rápido durante
 * caídas prolongadas de SMTP, Telegram o GOWA.
 */
@ConfigurationProperties(prefix = "notification.circuit-breaker")
public record CircuitBreakerProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("5") int failureThreshold,
        @DefaultValue("30s") Duration openDuration,
        @DefaultValue("1") int halfOpenMaxCalls
) {
}
