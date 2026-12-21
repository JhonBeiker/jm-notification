package com.jmcode.notification.migration.dto;

/**
 * Estado público de la sincronización saliente (sin exponer tokens) para que la UI
 * sepa si mostrar las acciones de push en el entorno actual.
 */
public record SyncStatusDto(
        boolean enabled,
        boolean configured,
        String targetUrl
) {
}
