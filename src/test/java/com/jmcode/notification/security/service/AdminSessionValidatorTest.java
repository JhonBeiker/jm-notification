package com.jmcode.notification.security.service;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.security.entity.AdminUser;
import com.jmcode.notification.security.model.AuthPrincipal;
import com.jmcode.notification.security.model.Role;
import com.jmcode.notification.security.repository.AdminUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AdminSessionValidatorTest {

    private AdminUserRepository repository;
    private AtomicReference<Instant> now;
    private AdminSessionValidator validator;

    @BeforeEach
    void setUp() {
        repository = mock(AdminUserRepository.class);
        now = new AtomicReference<>(Instant.parse("2026-01-01T10:00:00Z"));
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        validator = new AdminSessionValidator(repository, Duration.ofSeconds(30), clock);
    }

    @Test
    void cachesActiveStatusWithinTtlAndRefreshesAfterExpiry() {
        AdminUser user = admin(1L, Role.ADMIN, true, company(10L, true));
        when(repository.findById(1L)).thenReturn(Optional.of(user));
        AuthPrincipal principal = new AuthPrincipal(1L, "a@test.local", Role.ADMIN, 10L);

        assertTrue(validator.isActive(principal));
        now.set(Instant.parse("2026-01-01T10:00:20Z"));
        assertTrue(validator.isActive(principal));
        verify(repository, times(1)).findById(1L);

        now.set(Instant.parse("2026-01-01T10:00:31Z"));
        user.setActive(false);
        assertFalse(validator.isActive(principal));
        verify(repository, times(2)).findById(1L);
    }

    @Test
    void evictUserInvalidatesImmediately() {
        AdminUser user = admin(2L, Role.ADMIN, true, company(10L, true));
        when(repository.findById(2L)).thenReturn(Optional.of(user));
        AuthPrincipal principal = new AuthPrincipal(2L, "b@test.local", Role.ADMIN, 10L);

        assertTrue(validator.isActive(principal));
        user.setActive(false);
        validator.evictUser(2L);

        assertFalse(validator.isActive(principal));
        verify(repository, times(2)).findById(2L);
    }

    @Test
    void evictCompanyInvalidatesAllAdminsOfThatCompanyImmediately() {
        Company co = company(20L, true);
        AdminUser user = admin(3L, Role.ADMIN, true, co);
        when(repository.findById(3L)).thenReturn(Optional.of(user));
        AuthPrincipal principal = new AuthPrincipal(3L, "c@test.local", Role.ADMIN, 20L);

        assertTrue(validator.isActive(principal));
        co.setActive(false);
        validator.evictCompany(20L);

        assertFalse(validator.isActive(principal));
        verify(repository, times(2)).findById(3L);
    }

    @Test
    void rejectsWhenRoleOrCompanyChanged() {
        AdminUser user = admin(4L, Role.ADMIN, true, company(30L, true));
        when(repository.findById(4L)).thenReturn(Optional.of(user));

        assertFalse(validator.isActive(new AuthPrincipal(4L, "d@test.local", Role.SUPER_ADMIN, null)));
        assertFalse(validator.isActive(new AuthPrincipal(4L, "d@test.local", Role.ADMIN, 99L)));
    }

    private static Company company(Long id, boolean active) {
        Company c = new Company();
        c.setId(id);
        c.setActive(active);
        return c;
    }

    private static AdminUser admin(Long id, Role role, boolean active, Company company) {
        AdminUser u = new AdminUser();
        u.setId(id);
        u.setRole(role);
        u.setActive(active);
        u.setCompany(company);
        return u;
    }
}
