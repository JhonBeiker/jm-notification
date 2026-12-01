package com.jmcode.notification.migration.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.time.Instant;
import java.util.List;

/**
 * Paquete JSON autocontenido que produce {@code GET /api/v1/admin/migration/export}
 * y acepta directamente {@code POST /api/v1/admin/migration/import}.
 *
 * <p>Las referencias entre entidades usan códigos de negocio ({@code companyCode},
 * {@code clientCode}, nombre de plantilla) en vez de IDs numéricos para que el JSON
 * sea portable entre entornos con secuencias de BD distintas.
 */
public record MigrationExportBundle(
        @NotNull Integer schemaVersion,
        Instant exportedAt,
        Boolean includesSecrets,
        List<@Valid CompanyExportItem> companies,
        List<@Valid EmailAccountExportItem> emailAccounts,
        List<@Valid EmailTemplateExportItem> emailTemplates,
        List<@Valid TelegramBotExportItem> telegramBots
) {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    public boolean hasSecrets() {
        return Boolean.TRUE.equals(includesSecrets);
    }
}
