package com.jmcode.notification.security.service;

import com.jmcode.notification.dispatch.service.WebhookUrlValidator;
import com.jmcode.notification.email.service.PasswordEncryptor;
import com.jmcode.notification.security.config.AuthProperties;
import com.jmcode.notification.security.entity.ApiClient;
import com.jmcode.notification.security.repository.ApiClientRepository;
import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyScope;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class ApiClientService {

    private static final Logger log = LoggerFactory.getLogger(ApiClientService.class);
    private static final Duration DEFAULT_LAST_USED_DEBOUNCE = Duration.ofMinutes(1);

    private final ApiClientRepository repository;
    private final ApiKeyGenerator apiKeyGenerator;
    private final CompanyScope companyScope;
    private final TransactionTemplate transactionTemplate;
    private final WebhookUrlValidator webhookUrlValidator;
    private final PasswordEncryptor passwordEncryptor;
    private final Duration lastUsedDebounce;
    private final Clock clock;
    private final Map<Long, Instant> lastTouchedCache = new ConcurrentHashMap<>();

    @Autowired
    public ApiClientService(
            ApiClientRepository repository,
            ApiKeyGenerator apiKeyGenerator,
            CompanyScope companyScope,
            TransactionTemplate transactionTemplate,
            AuthProperties authProperties,
            WebhookUrlValidator webhookUrlValidator,
            PasswordEncryptor passwordEncryptor
    ) {
        this(repository, apiKeyGenerator, companyScope, transactionTemplate,
                webhookUrlValidator, passwordEncryptor,
                authProperties.apiKeyLastUsedDebounce() != null
                        ? authProperties.apiKeyLastUsedDebounce()
                        : DEFAULT_LAST_USED_DEBOUNCE,
                Clock.systemUTC());
    }

    ApiClientService(
            ApiClientRepository repository,
            ApiKeyGenerator apiKeyGenerator,
            CompanyScope companyScope,
            TransactionTemplate transactionTemplate,
            Duration lastUsedDebounce,
            Clock clock
    ) {
        this(repository, apiKeyGenerator, companyScope, transactionTemplate, null, null, lastUsedDebounce, clock);
    }

    ApiClientService(
            ApiClientRepository repository,
            ApiKeyGenerator apiKeyGenerator,
            CompanyScope companyScope,
            TransactionTemplate transactionTemplate,
            WebhookUrlValidator webhookUrlValidator,
            PasswordEncryptor passwordEncryptor,
            Duration lastUsedDebounce,
            Clock clock
    ) {
        this.repository = repository;
        this.apiKeyGenerator = apiKeyGenerator;
        this.companyScope = companyScope;
        this.transactionTemplate = transactionTemplate;
        this.webhookUrlValidator = webhookUrlValidator;
        this.passwordEncryptor = passwordEncryptor;
        this.lastUsedDebounce = lastUsedDebounce == null ? Duration.ZERO : lastUsedDebounce;
        this.clock = clock;
    }

    /** El ADMIN de una empresa sólo ve sus claves; el filtro que pida se ignora. */
    @Transactional(readOnly = true)
    public List<ApiClient> list(Long requestedCompanyId) {
        Long scoped = companyScope.filterCompanyId();
        if (scoped != null) {
            return repository.findAllByCompanyId(scoped);
        }
        return requestedCompanyId == null ? repository.findAll() : repository.findAllByCompanyId(requestedCompanyId);
    }

    @Transactional(readOnly = true)
    public ApiClient getById(Long id) {
        ApiClient client = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("ApiClient not found with id=" + id));
        companyScope.assertCanAccess(client.getCompany());
        return client;
    }

    /**
     * La clave siempre nace atada a una empresa: sin ella podría enviar por cualquier cuenta.
     * El ADMIN de una empresa recibe la suya de {@link CompanyScope}; el SUPER_ADMIN la indica.
     */
    @Transactional
    public CreatedApiClient create(String name, String contactEmail, Long requestedCompanyId) {
        Company company = companyScope.resolveOwner(requestedCompanyId);
        if (company == null) {
            throw new IllegalArgumentException("companyId is required: an API key must belong to a company");
        }
        if (repository.existsByCompanyIdAndNameIgnoreCase(company.getId(), name)) {
            throw new IllegalArgumentException("ApiClient already exists for name: " + name);
        }
        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();
        ApiClient client = new ApiClient();
        client.setCompany(company);
        client.setName(name.trim());
        client.setContactEmail(contactEmail == null ? null : contactEmail.trim().toLowerCase());
        client.setApiKeyHash(generated.hash());
        client.setApiKeyPrefix(generated.prefix());
        client.setActive(true);
        ApiClient saved = repository.save(client);
        return new CreatedApiClient(saved, generated.plainKey());
    }

    @Transactional
    public String rotateKey(Long id) {
        ApiClient client = getById(id);
        ApiKeyGenerator.GeneratedApiKey generated = apiKeyGenerator.generate();
        client.setApiKeyHash(generated.hash());
        client.setApiKeyPrefix(generated.prefix());
        client.setLastUsedAt(null);
        lastTouchedCache.remove(id);
        repository.save(client);
        return generated.plainKey();
    }

    @Transactional
    public ApiClient updateWebhook(Long id, String rawWebhookUrl, String rawWebhookSecret) {
        ApiClient client = getById(id);
        if (!StringUtils.hasText(rawWebhookUrl)) {
            client.setWebhookUrl(null);
            client.setWebhookSecret(null);
            return repository.save(client);
        }
        String normalizedUrl = rawWebhookUrl.trim();
        if (webhookUrlValidator != null) {
            webhookUrlValidator.validate(normalizedUrl);
        }
        client.setWebhookUrl(normalizedUrl);
        if (StringUtils.hasText(rawWebhookSecret)) {
            String trimmedSecret = rawWebhookSecret.trim();
            client.setWebhookSecret(passwordEncryptor != null
                    ? passwordEncryptor.encrypt(trimmedSecret)
                    : trimmedSecret);
        }
        return repository.save(client);
    }

    @Transactional
    public void delete(Long id) {
        ApiClient client = getById(id);
        lastTouchedCache.remove(id);
        repository.delete(client);
    }

    @Transactional
    public void touchLastUsed(Long id) {
        Instant now = Instant.now(clock);
        lastTouchedCache.put(id, now);
        repository.touchLastUsed(id, now);
    }

    /**
     * Actualiza {@code last_used_at} aplicando debounce en memoria para evitar un {@code UPDATE}
     * transaccional síncrono en cada petición autenticada con la misma API Key. No abre
     * transacción cuando la clave está dentro de la ventana de debounce.
     */
    public void touchLastUsedDebounced(Long id) {
        Instant now = Instant.now(clock);
        if (lastUsedDebounce.isZero() || lastUsedDebounce.isNegative()) {
            persistLastUsed(id, now);
            return;
        }
        AtomicBoolean shouldPersist = new AtomicBoolean(false);
        lastTouchedCache.compute(id, (key, previous) -> {
            if (previous == null || Duration.between(previous, now).compareTo(lastUsedDebounce) >= 0) {
                shouldPersist.set(true);
                return now;
            }
            return previous;
        });
        if (!shouldPersist.get()) {
            return;
        }
        try {
            persistLastUsed(id, now);
        } catch (RuntimeException ex) {
            lastTouchedCache.remove(id, now);
            log.warn("Failed to update last_used_at for apiClient id={}", id, ex);
        }
    }

    private void persistLastUsed(Long id, Instant now) {
        if (transactionTemplate != null) {
            transactionTemplate.executeWithoutResult(status -> repository.touchLastUsed(id, now));
        } else {
            repository.touchLastUsed(id, now);
        }
    }

    public record CreatedApiClient(ApiClient client, String plainKey) {
    }
}
