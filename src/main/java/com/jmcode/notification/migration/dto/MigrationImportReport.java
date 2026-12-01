package com.jmcode.notification.migration.dto;

import java.util.List;

/**
 * Resultado detallado de una operación de importación.
 */
public record MigrationImportReport(
        boolean dryRun,
        ConflictStrategy conflictStrategy,
        SectionResult companies,
        SectionResult emailAccounts,
        SectionResult emailTemplates,
        SectionResult telegramBots,
        List<String> warnings
) {
    public record SectionResult(int created, int updated, int skipped) {
        public static SectionResult empty() {
            return new SectionResult(0, 0, 0);
        }
    }
}
