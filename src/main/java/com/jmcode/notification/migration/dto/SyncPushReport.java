package com.jmcode.notification.migration.dto;

import java.time.Instant;

/**
 * Resultado de un push de sincronización hacia el entorno destino (Stage → Producción).
 */
public record SyncPushReport(
        String targetUrl,
        Instant syncedAt,
        MigrationImportReport report
) {
}
