package com.jmcode.notification.mcp.entity;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.mcp.model.McpScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

@Entity
@Table(
        name = "mcp_api_keys",
        indexes = {
                @Index(name = "idx_mcp_api_key_prefix", columnList = "key_prefix"),
                @Index(name = "idx_mcp_api_key_company", columnList = "company_id"),
                @Index(name = "idx_mcp_api_key_active", columnList = "active")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class McpApiKey {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Empresa dueña de la clave. Sólo puede ser {@code null} si fue creada por un
     * {@code SUPER_ADMIN} como clave global.
     */
    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "company_id")
    private Company company;

    @Column(nullable = false, length = 128)
    private String name;

    @Column(length = 255)
    private String description;

    @Column(name = "key_hash", nullable = false, unique = true, length = 128)
    private String keyHash;

    @Column(name = "key_prefix", nullable = false, length = 16)
    private String keyPrefix;

    @Column(nullable = false, length = 128)
    private String scopes;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "last_used_at")
    private Instant lastUsedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Set<McpScope> getScopeSet() {
        if (scopes == null || scopes.isBlank()) {
            return EnumSet.noneOf(McpScope.class);
        }
        return Arrays.stream(scopes.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(McpScope::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(McpScope.class)));
    }

    public void setScopeSet(Set<McpScope> scopeSet) {
        if (scopeSet == null || scopeSet.isEmpty()) {
            this.scopes = "";
            return;
        }
        this.scopes = scopeSet.stream()
                .sorted()
                .map(McpScope::name)
                .collect(Collectors.joining(","));
    }

    public boolean isExpired(Instant now) {
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
