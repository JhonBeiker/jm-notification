package com.jmcode.notification.mcp.service;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyScope;
import com.jmcode.notification.mcp.entity.McpApiKey;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.repository.McpApiKeyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpApiKeyServiceTest {

    private McpApiKeyRepository repository;
    private McpKeyGenerator keyGenerator;
    private CompanyScope companyScope;
    private McpApiKeyService service;

    @BeforeEach
    void setUp() {
        repository = mock(McpApiKeyRepository.class);
        keyGenerator = new McpKeyGenerator();
        companyScope = mock(CompanyScope.class);
        service = new McpApiKeyService(repository, keyGenerator, companyScope);
        when(repository.save(any(McpApiKey.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("Genera clave con prefijo jmm_ y almacena hash SHA-256")
    void createsCompanyScopedKeyWithPrefixAndHash() {
        Company acme = company(1L, "acme");
        when(companyScope.unrestricted()).thenReturn(false);
        when(companyScope.resolveOwner(null)).thenReturn(acme);
        when(repository.existsByCompanyIdAndNameIgnoreCase(1L, "Claude Agent")).thenReturn(false);

        McpApiKeyService.CreatedMcpApiKey created = service.create(
                "Claude Agent",
                "Edita plantillas",
                null,
                Set.of(McpScope.READ, McpScope.WRITE),
                Instant.now().plusSeconds(3600)
        );

        assertThat(created.plainKey()).startsWith("jmm_");
        assertThat(created.key().getKeyPrefix()).isEqualTo(created.plainKey().substring(0, 12));
        assertThat(created.key().getKeyHash()).isEqualTo(keyGenerator.hash(created.plainKey()));
        assertThat(created.key().getScopeSet()).containsExactlyInAnyOrder(McpScope.READ, McpScope.WRITE);
        assertThat(created.key().isActive()).isTrue();
    }

    @Test
    @DisplayName("ADMIN de empresa no puede otorgar scope ADMIN")
    void companyAdminCannotGrantAdminScope() {
        when(companyScope.unrestricted()).thenReturn(false);

        assertThatThrownBy(() -> service.create(
                "Escalated", null, 1L, Set.of(McpScope.READ, McpScope.ADMIN), null))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Scope ADMIN solo se permite en claves globales (companyId null)")
    void adminScopeRequiresGlobalKey() {
        Company acme = company(1L, "acme");
        when(companyScope.unrestricted()).thenReturn(true);
        when(companyScope.resolveOwner(1L)).thenReturn(acme);

        assertThatThrownBy(() -> service.create(
                "BadAdmin", null, 1L, Set.of(McpScope.ADMIN), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("global");
    }

    @Test
    @DisplayName("Rechaza expiresAt en el pasado")
    void rejectsPastExpiration() {
        when(companyScope.unrestricted()).thenReturn(true);
        when(companyScope.resolveOwner(null)).thenReturn(null);

        assertThatThrownBy(() -> service.create(
                "Expired", null, null, Set.of(McpScope.READ), Instant.now().minusSeconds(60)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("future");
    }

    @Test
    @DisplayName("Rotar clave reemplaza hash y prefijo")
    void rotateKeyUpdatesHashAndPrefix() {
        McpApiKey existing = new McpApiKey();
        existing.setId(5L);
        existing.setKeyHash("old-hash");
        existing.setKeyPrefix("jmm_oldprefi");
        when(repository.findById(5L)).thenReturn(Optional.of(existing));

        McpApiKeyService.CreatedMcpApiKey rotated = service.rotateKey(5L);

        assertThat(rotated.plainKey()).startsWith("jmm_");
        assertThat(existing.getKeyHash()).isNotEqualTo("old-hash");
        assertThat(existing.getKeyHash()).isEqualTo(keyGenerator.hash(rotated.plainKey()));
        verify(repository).save(existing);
    }

    private static Company company(Long id, String code) {
        Company c = new Company();
        c.setId(id);
        c.setCode(code);
        c.setName(code);
        c.setActive(true);
        return c;
    }
}
