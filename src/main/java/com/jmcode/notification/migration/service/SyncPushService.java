package com.jmcode.notification.migration.service;

import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.email.entity.EmailTemplate;
import com.jmcode.notification.email.repository.EmailTemplateRepository;
import com.jmcode.notification.email.service.EmailTemplateService;
import com.jmcode.notification.migration.client.RemoteSyncClient;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.EmailTemplateExportItem;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationScope;
import com.jmcode.notification.migration.dto.SyncPushReport;
import com.jmcode.notification.migration.dto.SyncStatusDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Orquesta el envío de configuración desde el entorno actual (Stage) hacia el entorno
 * destino (Producción) usando {@link RemoteSyncClient}.
 */
@Service
@RequiredArgsConstructor
public class SyncPushService {

    private final NotificationProperties properties;
    private final EmailTemplateService emailTemplateService;
    private final EmailTemplateRepository emailTemplateRepository;
    private final MigrationService migrationService;
    private final CompanyScope companyScope;
    private final RemoteSyncClient remoteSyncClient;
    private final TransactionTemplate transactionTemplate;

    public SyncStatusDto getStatus() {
        NotificationProperties.Sync sync = properties.sync();
        boolean configured = sync.isOutboundConfigured();
        String targetUrl = sync.enabled() && configured ? sync.normalizedTargetUrl() : null;
        return new SyncStatusDto(sync.enabled(), configured, targetUrl);
    }

    /**
     * Empuja una única plantilla de correo a Producción. Respeta {@link CompanyScope}
     * y actualiza {@code lastSyncedAt} sin tocar {@code updatedAt} cuando el push es real
     * y la plantilla fue creada o actualizada en destino.
     */
    public SyncPushReport pushEmailTemplate(Long templateId, ConflictStrategy conflictStrategy, boolean dryRun) {
        ensureOutboundReady();
        ConflictStrategy strategy = conflictStrategy == null ? ConflictStrategy.UPSERT : conflictStrategy;

        EmailTemplate template = emailTemplateService.getById(templateId);
        Instant now = Instant.now();
        MigrationExportBundle bundle = new MigrationExportBundle(
                MigrationExportBundle.CURRENT_SCHEMA_VERSION,
                now,
                false,
                null,
                null,
                List.of(EmailTemplateExportItem.from(template)),
                null
        );

        MigrationImportReport report = remoteSyncClient.push(
                bundle, Set.of(MigrationScope.EMAIL_TEMPLATES), strategy, dryRun);

        Instant syncedAt = Instant.now();
        if (!dryRun && wasApplied(report.emailTemplates())) {
            markTemplatesSynced(List.of(template.getId()), syncedAt);
        }
        return new SyncPushReport(properties.sync().normalizedTargetUrl(), syncedAt, report);
    }

    /**
     * Empuja un lote de configuración a Producción. Si {@code include} se omite, empuja
     * únicamente {@link MigrationScope#EMAIL_TEMPLATES}.
     */
    public SyncPushReport pushMigration(
            Set<MigrationScope> requestedScopes,
            Long companyId,
            boolean includeSecrets,
            ConflictStrategy conflictStrategy,
            boolean dryRun
    ) {
        ensureOutboundReady();
        ConflictStrategy strategy = conflictStrategy == null ? ConflictStrategy.UPSERT : conflictStrategy;
        Set<MigrationScope> scopes = (requestedScopes == null || requestedScopes.isEmpty())
                ? EnumSet.of(MigrationScope.EMAIL_TEMPLATES)
                : EnumSet.copyOf(requestedScopes);

        MigrationExportBundle bundle = migrationService.exportData(scopes, companyId, includeSecrets);
        List<Long> templateIds = scopes.contains(MigrationScope.EMAIL_TEMPLATES)
                ? resolveExportedTemplateIds(companyId)
                : List.of();

        MigrationImportReport report = remoteSyncClient.push(bundle, scopes, strategy, dryRun);

        Instant syncedAt = Instant.now();
        if (!dryRun && !templateIds.isEmpty() && wasApplied(report.emailTemplates())) {
            markTemplatesSynced(templateIds, syncedAt);
        }
        return new SyncPushReport(properties.sync().normalizedTargetUrl(), syncedAt, report);
    }

    private void ensureOutboundReady() {
        NotificationProperties.Sync sync = properties.sync();
        if (!sync.enabled()) {
            throw new IllegalStateException("Outbound sync is disabled (notification.sync.enabled=false)");
        }
        if (!sync.isOutboundConfigured()) {
            throw new IllegalStateException("Outbound sync is not configured (targetUrl and targetToken are required)");
        }
    }

    private List<Long> resolveExportedTemplateIds(Long requestedCompanyId) {
        Long ownCompanyId = companyScope.filterCompanyId();
        Long effectiveCompanyId = ownCompanyId != null ? ownCompanyId : requestedCompanyId;
        List<EmailTemplate> templates = effectiveCompanyId == null
                ? emailTemplateRepository.findAll()
                : emailTemplateRepository.findAllByCompanyId(effectiveCompanyId);
        return templates.stream().map(EmailTemplate::getId).toList();
    }

    private void markTemplatesSynced(List<Long> ids, Instant syncedAt) {
        transactionTemplate.executeWithoutResult(status -> emailTemplateRepository.markSyncedAt(ids, syncedAt));
    }

    private static boolean wasApplied(MigrationImportReport.SectionResult result) {
        return result != null && (result.created() > 0 || result.updated() > 0);
    }
}
