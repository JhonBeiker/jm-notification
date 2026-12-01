package com.jmcode.notification.migration.dto;

/**
 * Secciones seleccionables para exportar o importar configuración entre entornos (p. ej. stage → prod).
 */
public enum MigrationScope {
    COMPANIES,
    EMAIL_ACCOUNTS,
    EMAIL_TEMPLATES,
    TELEGRAM_BOTS
}
