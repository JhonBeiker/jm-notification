package com.jmcode.notification.mcp.service;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.mcp.entity.McpApiKey;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.repository.McpApiKeyRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class McpApiKeyService {

    private static final Duration LAST_USED_DEBOUNCE = Duration.ofMinutes(1);

    private final McpApiKeyRepository repository;
    private final McpKeyGenerator keyGenerator;
    private final CompanyScope companyScope;
    private final Map<Long, Instant> lastTouchedCache = new ConcurrentHashMap<>();

    @Transactional(readOnly = true)
    public List<McpApiKey> list(Long requestedCompanyId) {
        Long scoped = companyScope.filterCompanyId();
        if (scoped != null) {
            return repository.findAllByCompanyId(scoped);
        }
        return requestedCompanyId == null
                ? repository.findAll()
                : repository.findAllByCompanyId(requestedCompanyId);
    }

    @Transactional(readOnly = true)
    public McpApiKey getById(Long id) {
        McpApiKey key = repository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("McpApiKey not found with id=" + id));
        companyScope.assertCanAccess(key.getCompany());
        return key;
    }

    @Transactional
    public CreatedMcpApiKey create(
            String name,
            String description,
            Long requestedCompanyId,
            Set<McpScope> requestedScopes,
            Instant expiresAt
    ) {
        if (requestedScopes == null || requestedScopes.isEmpty()) {
            throw new IllegalArgumentException("At least one MCP scope is required");
        }
        Set<McpScope> scopes = EnumSet.copyOf(requestedScopes);

        if (!companyScope.unrestricted() && scopes.contains(McpScope.ADMIN)) {
            throw new AccessDeniedException("Only SUPER_ADMIN can grant ADMIN MCP scope");
        }

        Company company = companyScope.resolveOwner(requestedCompanyId);
        if (scopes.contains(McpScope.ADMIN) && company != null) {
            throw new IllegalArgumentException("ADMIN scope is only allowed on global MCP keys (omit companyId)");
        }

        if (expiresAt != null && !expiresAt.isAfter(Instant.now())) {
            throw new IllegalArgumentException("expiresAt must be in the future");
        }

        String trimmedName = name.trim();
        boolean duplicate = company == null
                ? repository.existsByCompanyIsNullAndNameIgnoreCase(trimmedName)
                : repository.existsByCompanyIdAndNameIgnoreCase(company.getId(), trimmedName);
        if (duplicate) {
            throw new IllegalArgumentException("McpApiKey already exists for name: " + trimmedName);
        }

        McpKeyGenerator.GeneratedMcpKey generated = keyGenerator.generate();
        McpApiKey entity = new McpApiKey();
        entity.setCompany(company);
        entity.setName(trimmedName);
        entity.setDescription(description == null || description.isBlank() ? null : description.trim());
        entity.setKeyHash(generated.hash());
        entity.setKeyPrefix(generated.prefix());
        entity.setScopeSet(scopes);
        entity.setActive(true);
        entity.setExpiresAt(expiresAt);

        McpApiKey saved = repository.save(entity);
        return new CreatedMcpApiKey(saved, generated.plainKey());
    }

    @Transactional
    public CreatedMcpApiKey rotateKey(Long id) {
        McpApiKey entity = getById(id);
        McpKeyGenerator.GeneratedMcpKey generated = keyGenerator.generate();
        entity.setKeyHash(generated.hash());
        entity.setKeyPrefix(generated.prefix());
        entity.setLastUsedAt(null);
        lastTouchedCache.remove(id);
        McpApiKey saved = repository.save(entity);
        return new CreatedMcpApiKey(saved, generated.plainKey());
    }

    @Transactional
    public McpApiKey setActive(Long id, boolean active) {
        McpApiKey entity = getById(id);
        entity.setActive(active);
        return repository.save(entity);
    }

    @Transactional
    public void delete(Long id) {
        McpApiKey entity = getById(id);
        lastTouchedCache.remove(id);
        repository.delete(entity);
    }

    @Transactional
    public void touchLastUsedDebounced(Long id) {
        Instant now = Instant.now();
        Instant previous = lastTouchedCache.get(id);
        if (previous != null && Duration.between(previous, now).compareTo(LAST_USED_DEBOUNCE) < 0) {
            return;
        }
        lastTouchedCache.put(id, now);
        repository.touchLastUsed(id, now);
    }

    public record CreatedMcpApiKey(McpApiKey key, String plainKey) {
    }
}
