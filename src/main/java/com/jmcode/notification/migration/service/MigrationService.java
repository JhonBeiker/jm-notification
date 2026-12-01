package com.jmcode.notification.migration.service;

import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.repository.CompanyRepository;
import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.email.entity.EmailAccount;
import com.jmcode.notification.email.entity.EmailTemplate;
import com.jmcode.notification.email.repository.EmailAccountRepository;
import com.jmcode.notification.email.repository.EmailTemplateRepository;
import com.jmcode.notification.email.service.EmailAccountManager;
import com.jmcode.notification.email.service.EmailTemplateRenderer;
import com.jmcode.notification.email.service.PasswordEncryptor;
import com.jmcode.notification.migration.dto.CompanyExportItem;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.EmailAccountExportItem;
import com.jmcode.notification.migration.dto.EmailTemplateExportItem;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationImportReport.SectionResult;
import com.jmcode.notification.migration.dto.MigrationScope;
import com.jmcode.notification.migration.dto.TelegramBotExportItem;
import com.jmcode.notification.telegram.entity.TelegramBotAccount;
import com.jmcode.notification.telegram.repository.TelegramBotAccountRepository;
import com.jmcode.notification.telegram.service.TelegramBotAccountManager;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Exportación e importación selectiva de configuración (empresas, cuentas SMTP, plantillas
 * de correo y bots de Telegram) en JSON portable entre entornos (p. ej. stage → producción).
 */
@Service
@RequiredArgsConstructor
public class MigrationService {

    private static final String HTML = "html";
    private static final String TEXT = "text";

    private final CompanyRepository companyRepository;
    private final EmailAccountRepository emailAccountRepository;
    private final EmailTemplateRepository emailTemplateRepository;
    private final TelegramBotAccountRepository telegramBotAccountRepository;
    private final PasswordEncryptor passwordEncryptor;
    private final EmailAccountManager emailAccountManager;
    private final EmailTemplateRenderer emailTemplateRenderer;
    private final TelegramBotAccountManager telegramBotAccountManager;
    private final CompanyScope companyScope;

    @Transactional(readOnly = true)
    public MigrationExportBundle exportData(
            Set<MigrationScope> requestedScopes,
            Long requestedCompanyId,
            boolean includeSecrets
    ) {
        Long effectiveCompanyId = resolveExportCompanyId(requestedCompanyId);
        Set<MigrationScope> scopes = resolveExportScopes(requestedScopes);

        List<CompanyExportItem> companies = scopes.contains(MigrationScope.COMPANIES)
                ? exportCompanies(effectiveCompanyId)
                : null;
        List<EmailAccountExportItem> emailAccounts = scopes.contains(MigrationScope.EMAIL_ACCOUNTS)
                ? exportEmailAccounts(effectiveCompanyId, includeSecrets)
                : null;
        List<EmailTemplateExportItem> emailTemplates = scopes.contains(MigrationScope.EMAIL_TEMPLATES)
                ? exportEmailTemplates(effectiveCompanyId)
                : null;
        List<TelegramBotExportItem> telegramBots = scopes.contains(MigrationScope.TELEGRAM_BOTS)
                ? exportTelegramBots(effectiveCompanyId, includeSecrets)
                : null;

        return new MigrationExportBundle(
                MigrationExportBundle.CURRENT_SCHEMA_VERSION,
                Instant.now(),
                includeSecrets,
                companies,
                emailAccounts,
                emailTemplates,
                telegramBots
        );
    }

    @Transactional
    public MigrationImportReport importData(
            MigrationExportBundle bundle,
            Set<MigrationScope> requestedScopes,
            ConflictStrategy conflictStrategy,
            boolean dryRun
    ) {
        if (bundle.schemaVersion() == null || bundle.schemaVersion() != MigrationExportBundle.CURRENT_SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported migration schemaVersion: " + bundle.schemaVersion());
        }
        ConflictStrategy strategy = conflictStrategy == null ? ConflictStrategy.UPSERT : conflictStrategy;
        Set<MigrationScope> scopes = resolveImportScopes(bundle, requestedScopes);

        List<String> warnings = new ArrayList<>();
        SectionResult companiesResult = scopes.contains(MigrationScope.COMPANIES)
                ? importCompanies(bundle.companies(), strategy)
                : SectionResult.empty();
        SectionResult emailAccountsResult = scopes.contains(MigrationScope.EMAIL_ACCOUNTS)
                ? importEmailAccounts(bundle.emailAccounts(), strategy, warnings)
                : SectionResult.empty();
        SectionResult emailTemplatesResult = scopes.contains(MigrationScope.EMAIL_TEMPLATES)
                ? importEmailTemplates(bundle.emailTemplates(), strategy)
                : SectionResult.empty();
        SectionResult telegramBotsResult = scopes.contains(MigrationScope.TELEGRAM_BOTS)
                ? importTelegramBots(bundle.telegramBots(), bundle.hasSecrets(), strategy, warnings)
                : SectionResult.empty();

        if (dryRun && TransactionSynchronizationManager.isActualTransactionActive()) {
            companyRepository.flush();
            emailAccountRepository.flush();
            emailTemplateRepository.flush();
            telegramBotAccountRepository.flush();
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
        }

        return new MigrationImportReport(
                dryRun,
                strategy,
                companiesResult,
                emailAccountsResult,
                emailTemplatesResult,
                telegramBotsResult,
                List.copyOf(warnings)
        );
    }

    private Long resolveExportCompanyId(Long requestedCompanyId) {
        Long ownCompanyId = companyScope.filterCompanyId();
        if (ownCompanyId != null) {
            if (requestedCompanyId != null && !requestedCompanyId.equals(ownCompanyId)) {
                throw new AccessDeniedException("Cannot export data of another company");
            }
            return ownCompanyId;
        }
        if (requestedCompanyId != null && !companyRepository.existsById(requestedCompanyId)) {
            throw new EntityNotFoundException("Company not found with id=" + requestedCompanyId);
        }
        return requestedCompanyId;
    }

    private Set<MigrationScope> resolveExportScopes(Set<MigrationScope> requestedScopes) {
        if (requestedScopes == null || requestedScopes.isEmpty()) {
            return companyScope.unrestricted()
                    ? EnumSet.allOf(MigrationScope.class)
                    : EnumSet.of(
                            MigrationScope.EMAIL_ACCOUNTS,
                            MigrationScope.EMAIL_TEMPLATES,
                            MigrationScope.TELEGRAM_BOTS);
        }
        if (!companyScope.unrestricted() && requestedScopes.contains(MigrationScope.COMPANIES)) {
            throw new AccessDeniedException("Only SUPER_ADMIN can export companies");
        }
        return EnumSet.copyOf(requestedScopes);
    }

    private Set<MigrationScope> resolveImportScopes(MigrationExportBundle bundle, Set<MigrationScope> requestedScopes) {
        Set<MigrationScope> scopes;
        if (requestedScopes != null && !requestedScopes.isEmpty()) {
            scopes = EnumSet.copyOf(requestedScopes);
        } else {
            scopes = EnumSet.noneOf(MigrationScope.class);
            if (bundle.companies() != null && !bundle.companies().isEmpty()) {
                scopes.add(MigrationScope.COMPANIES);
            }
            if (bundle.emailAccounts() != null) {
                scopes.add(MigrationScope.EMAIL_ACCOUNTS);
            }
            if (bundle.emailTemplates() != null) {
                scopes.add(MigrationScope.EMAIL_TEMPLATES);
            }
            if (bundle.telegramBots() != null) {
                scopes.add(MigrationScope.TELEGRAM_BOTS);
            }
        }
        if (!companyScope.unrestricted() && scopes.contains(MigrationScope.COMPANIES)) {
            throw new AccessDeniedException("Only SUPER_ADMIN can import companies");
        }
        return scopes;
    }

    private List<CompanyExportItem> exportCompanies(Long companyId) {
        List<Company> companies = companyId == null
                ? companyRepository.findAll()
                : companyRepository.findById(companyId).map(List::of).orElse(List.of());
        return companies.stream()
                .sorted(Comparator.comparing(Company::getCode, String.CASE_INSENSITIVE_ORDER))
                .map(CompanyExportItem::from)
                .toList();
    }

    private List<EmailAccountExportItem> exportEmailAccounts(Long companyId, boolean includeSecrets) {
        List<EmailAccount> accounts = companyId == null
                ? emailAccountRepository.findAll()
                : emailAccountRepository.findAllByCompanyId(companyId);
        return accounts.stream()
                .sorted(Comparator.comparing(EmailAccount::getClientCode, String.CASE_INSENSITIVE_ORDER))
                .map(account -> EmailAccountExportItem.from(
                        account,
                        includeSecrets ? passwordEncryptor.decrypt(account.getPassword()) : null))
                .toList();
    }

    private List<EmailTemplateExportItem> exportEmailTemplates(Long companyId) {
        List<EmailTemplate> templates = companyId == null
                ? emailTemplateRepository.findAll()
                : emailTemplateRepository.findAllByCompanyId(companyId);
        return templates.stream()
                .sorted(Comparator
                        .comparing((EmailTemplate t) -> t.getCompany() == null ? "" : t.getCompany().getCode(),
                                String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(EmailTemplate::getName, String.CASE_INSENSITIVE_ORDER))
                .map(EmailTemplateExportItem::from)
                .toList();
    }

    private List<TelegramBotExportItem> exportTelegramBots(Long companyId, boolean includeSecrets) {
        List<TelegramBotAccount> bots = companyId == null
                ? telegramBotAccountRepository.findAll()
                : telegramBotAccountRepository.findAllByCompanyId(companyId);
        return bots.stream()
                .sorted(Comparator.comparing(TelegramBotAccount::getClientCode, String.CASE_INSENSITIVE_ORDER))
                .map(bot -> TelegramBotExportItem.from(bot, includeSecrets))
                .toList();
    }

    private SectionResult importCompanies(List<CompanyExportItem> items, ConflictStrategy strategy) {
        if (items == null || items.isEmpty()) {
            return SectionResult.empty();
        }
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (CompanyExportItem item : items) {
            String code = item.code().trim().toLowerCase();
            Optional<Company> existing = companyRepository.findByCodeIgnoreCase(code);
            if (existing.isPresent()) {
                if (strategy == ConflictStrategy.FAIL) {
                    throw new ConflictException("Company already exists for code: " + code);
                }
                if (strategy == ConflictStrategy.SKIP) {
                    skipped++;
                    continue;
                }
                companyRepository.save(item.applyTo(existing.get()));
                updated++;
            } else {
                companyRepository.save(item.applyTo(new Company()));
                created++;
            }
        }
        return new SectionResult(created, updated, skipped);
    }

    private SectionResult importEmailAccounts(
            List<EmailAccountExportItem> items,
            ConflictStrategy strategy,
            List<String> warnings
    ) {
        if (items == null || items.isEmpty()) {
            return SectionResult.empty();
        }
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (EmailAccountExportItem item : items) {
            Company owner = resolveTargetCompany(item.companyCode());
            if (Boolean.TRUE.equals(item.isDefault()) && !companyScope.unrestricted()) {
                throw new AccessDeniedException("Only a SUPER_ADMIN can set the global default email account");
            }
            String clientCode = item.clientCode().trim();
            Optional<EmailAccount> existingOpt = emailAccountRepository.findByClientCodeIgnoreCase(clientCode);
            if (existingOpt.isPresent()) {
                EmailAccount existing = existingOpt.get();
                companyScope.assertCanAccess(existing.getCompany());
                if (strategy == ConflictStrategy.FAIL) {
                    throw new ConflictException("Email account already exists for clientCode: " + clientCode);
                }
                if (strategy == ConflictStrategy.SKIP) {
                    skipped++;
                    continue;
                }
                item.applyTo(existing);
                existing.setCompany(owner);
                if (StringUtils.hasText(item.password())) {
                    existing.setPassword(passwordEncryptor.encrypt(item.password()));
                } else {
                    warnings.add("Email account '" + clientCode
                            + "': password omitted in bundle, kept existing password");
                }
                if (existing.isDefault()) {
                    clearPreviousDefaultEmail(existing);
                }
                EmailAccount saved = emailAccountRepository.save(existing);
                emailAccountManager.evict(saved.getClientCode());
                updated++;
            } else {
                if (!StringUtils.hasText(item.password())) {
                    throw new IllegalArgumentException("Email account '" + clientCode
                            + "' requires a password on creation (export with includeSecrets=true or provide password)");
                }
                EmailAccount entity = item.applyTo(new EmailAccount());
                entity.setCompany(owner);
                entity.setPassword(passwordEncryptor.encrypt(item.password()));
                if (entity.isDefault()) {
                    clearPreviousDefaultEmail(entity);
                }
                EmailAccount saved = emailAccountRepository.save(entity);
                emailAccountManager.evict(saved.getClientCode());
                created++;
            }
        }
        return new SectionResult(created, updated, skipped);
    }

    private SectionResult importEmailTemplates(List<EmailTemplateExportItem> items, ConflictStrategy strategy) {
        if (items == null || items.isEmpty()) {
            return SectionResult.empty();
        }
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (EmailTemplateExportItem item : items) {
            Company owner = resolveTargetCompany(item.companyCode());
            String name = item.name().trim();
            Optional<EmailTemplate> existingOpt = owner == null
                    ? emailTemplateRepository.findByCompanyIsNullAndNameIgnoreCase(name)
                    : emailTemplateRepository.findByCompanyIdAndNameIgnoreCase(owner.getId(), name);
            if (existingOpt.isPresent()) {
                if (strategy == ConflictStrategy.FAIL) {
                    throw new ConflictException("Email template already exists: " + name);
                }
                if (strategy == ConflictStrategy.SKIP) {
                    skipped++;
                    continue;
                }
                EmailTemplate existing = item.applyTo(existingOpt.get());
                existing.setCompany(owner);
                ensureContentType(existing);
                emailTemplateRepository.save(existing);
                updated++;
            } else {
                EmailTemplate entity = item.applyTo(new EmailTemplate());
                entity.setCompany(owner);
                ensureContentType(entity);
                emailTemplateRepository.save(entity);
                created++;
            }
        }
        return new SectionResult(created, updated, skipped);
    }

    private SectionResult importTelegramBots(
            List<TelegramBotExportItem> items,
            boolean bundleIncludesSecrets,
            ConflictStrategy strategy,
            List<String> warnings
    ) {
        if (items == null || items.isEmpty()) {
            return SectionResult.empty();
        }
        int created = 0;
        int updated = 0;
        int skipped = 0;
        for (TelegramBotExportItem item : items) {
            Company owner = resolveTargetCompany(item.companyCode());
            if (Boolean.TRUE.equals(item.isDefault()) && !companyScope.unrestricted()) {
                throw new AccessDeniedException("Only a SUPER_ADMIN can set the global default telegram bot account");
            }
            String clientCode = item.clientCode().trim();
            Optional<TelegramBotAccount> existingOpt = telegramBotAccountRepository.findByClientCodeIgnoreCase(clientCode);
            if (existingOpt.isPresent()) {
                TelegramBotAccount existing = existingOpt.get();
                companyScope.assertCanAccess(existing.getCompany());
                if (strategy == ConflictStrategy.FAIL) {
                    throw new ConflictException("Telegram bot account already exists for clientCode: " + clientCode);
                }
                if (strategy == ConflictStrategy.SKIP) {
                    skipped++;
                    continue;
                }
                item.applyTo(existing);
                existing.setCompany(owner);
                if (StringUtils.hasText(item.botToken())) {
                    existing.setBotToken(item.botToken().trim());
                } else {
                    warnings.add("Telegram bot '" + clientCode
                            + "': botToken omitted in bundle, kept existing token");
                }
                if (bundleIncludesSecrets || StringUtils.hasText(item.webhookSecret())) {
                    existing.setWebhookSecret(trimToNull(item.webhookSecret()));
                }
                if (existing.isDefault()) {
                    clearPreviousDefaultTelegram(existing);
                }
                TelegramBotAccount saved = telegramBotAccountRepository.save(existing);
                telegramBotAccountManager.evict(saved.getClientCode());
                updated++;
            } else {
                if (!StringUtils.hasText(item.botToken())) {
                    throw new IllegalArgumentException("Telegram bot '" + clientCode
                            + "' requires a botToken on creation (export with includeSecrets=true or provide botToken)");
                }
                TelegramBotAccount entity = item.applyTo(new TelegramBotAccount());
                entity.setCompany(owner);
                entity.setBotToken(item.botToken().trim());
                entity.setWebhookSecret(trimToNull(item.webhookSecret()));
                if (entity.isDefault()) {
                    clearPreviousDefaultTelegram(entity);
                }
                TelegramBotAccount saved = telegramBotAccountRepository.save(entity);
                telegramBotAccountManager.evict(saved.getClientCode());
                created++;
            }
        }
        return new SectionResult(created, updated, skipped);
    }

    /**
     * Resuelve la empresa destino a partir de {@code companyCode}.
     * Un ADMIN siempre importa dentro de su propia empresa y se rechaza con 403 si el JSON
     * apunta a otra empresa. Un SUPER_ADMIN puede apuntar a cualquier empresa existente
     * (incluida una recién creada en el mismo bundle) o dejarla nula.
     */
    private Company resolveTargetCompany(String companyCode) {
        if (!companyScope.unrestricted()) {
            Company own = companyScope.resolveOwner(null);
            if (StringUtils.hasText(companyCode) && !own.getCode().equalsIgnoreCase(companyCode.trim())) {
                throw new AccessDeniedException("Cannot import records for another company: " + companyCode);
            }
            return own;
        }
        if (!StringUtils.hasText(companyCode)) {
            return null;
        }
        String normalized = companyCode.trim().toLowerCase();
        return companyRepository.findByCodeIgnoreCase(normalized)
                .orElseThrow(() -> new IllegalArgumentException("Company not found for code: " + normalized));
    }

    private void ensureContentType(EmailTemplate template) {
        if (!StringUtils.hasText(template.getContentType())) {
            template.setContentType(emailTemplateRenderer.looksLikeHtml(template.getContent()) ? HTML : TEXT);
        }
    }

    private void clearPreviousDefaultEmail(EmailAccount account) {
        emailAccountRepository.findByIsDefaultTrueAndActiveTrue()
                .filter(existing -> !existing.getId().equals(account.getId()))
                .ifPresent(existing -> {
                    existing.setDefault(false);
                    emailAccountRepository.save(existing);
                });
    }

    private void clearPreviousDefaultTelegram(TelegramBotAccount account) {
        telegramBotAccountRepository.findByIsDefaultTrueAndActiveTrue()
                .filter(existing -> !existing.getId().equals(account.getId()))
                .ifPresent(existing -> {
                    existing.setDefault(false);
                    telegramBotAccountRepository.save(existing);
                });
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
