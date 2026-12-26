package com.jmcode.notification.security.service;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.security.config.AuthProperties;
import com.jmcode.notification.security.entity.AdminUser;
import com.jmcode.notification.security.model.AuthPrincipal;
import com.jmcode.notification.security.model.Role;
import com.jmcode.notification.security.repository.AdminUserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Verifica que el {@link AdminUser} y su {@link Company} asociados a un JWT siguen activos
 * y conservan el mismo rol/ámbito. Usa una caché corta en memoria con invalidación inmediata
 * al actualizar/desactivar usuarios o empresas.
 */
@Service
public class AdminSessionValidator {

    private static final Duration DEFAULT_CACHE_TTL = Duration.ofSeconds(30);

    private final AdminUserRepository adminUserRepository;
    private final Duration cacheTtl;
    private final Clock clock;
    private final Map<Long, CachedUserState> cache = new ConcurrentHashMap<>();

    @Autowired
    public AdminSessionValidator(AdminUserRepository adminUserRepository, AuthProperties authProperties) {
        this(adminUserRepository,
                authProperties.jwtStatusCacheTtl() != null ? authProperties.jwtStatusCacheTtl() : DEFAULT_CACHE_TTL,
                Clock.systemUTC());
    }

    AdminSessionValidator(AdminUserRepository adminUserRepository, Duration cacheTtl, Clock clock) {
        this.adminUserRepository = adminUserRepository;
        this.cacheTtl = cacheTtl == null ? Duration.ZERO : cacheTtl;
        this.clock = clock;
    }

    public boolean isActive(AuthPrincipal principal) {
        if (principal == null || principal.userId() == null) {
            return false;
        }
        Instant now = Instant.now(clock);
        CachedUserState state = resolveState(principal.userId(), now);
        return state.active()
                && state.role() == principal.role()
                && Objects.equals(state.companyId(), principal.companyId());
    }

    public void evictUser(Long userId) {
        if (userId != null) {
            cache.remove(userId);
        }
    }

    public void evictCompany(Long companyId) {
        if (companyId == null) {
            return;
        }
        cache.entrySet().removeIf(entry -> companyId.equals(entry.getValue().companyId()));
    }

    public void clear() {
        cache.clear();
    }

    private CachedUserState resolveState(Long userId, Instant now) {
        if (!cacheTtl.isZero() && !cacheTtl.isNegative()) {
            CachedUserState cached = cache.get(userId);
            if (cached != null && now.isBefore(cached.expiresAt())) {
                return cached;
            }
        }
        CachedUserState fresh = loadFromDatabase(userId, now);
        if (!cacheTtl.isZero() && !cacheTtl.isNegative()) {
            cache.put(userId, fresh);
        }
        return fresh;
    }

    private CachedUserState loadFromDatabase(Long userId, Instant now) {
        Optional<AdminUser> found = adminUserRepository.findById(userId);
        Instant expiresAt = now.plus(cacheTtl);
        if (found.isEmpty()) {
            return new CachedUserState(false, null, null, expiresAt);
        }
        AdminUser user = found.get();
        Company company = user.getCompany();
        Long companyId = company == null ? null : company.getId();
        boolean active = user.isActive() && (company == null || company.isActive());
        return new CachedUserState(active, user.getRole(), companyId, expiresAt);
    }

    private record CachedUserState(boolean active, Role role, Long companyId, Instant expiresAt) {
    }
}
