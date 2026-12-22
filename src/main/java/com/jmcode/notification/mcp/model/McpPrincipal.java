package com.jmcode.notification.mcp.model;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Principal autenticado por {@code McpAuthFilter} a partir de una clave {@code jmm_...}.
 * Si {@code companyId == null}, la clave es global (creada por un {@code SUPER_ADMIN}).
 */
public record McpPrincipal(
        Long keyId,
        String keyPrefix,
        Long companyId,
        String companyCode,
        Set<McpScope> scopes
) {
    public McpPrincipal {
        scopes = scopes == null || scopes.isEmpty()
                ? Collections.emptySet()
                : Collections.unmodifiableSet(EnumSet.copyOf(scopes));
    }

    public boolean isGlobal() {
        return companyId == null;
    }

    public boolean hasScope(McpScope scope) {
        return scope != null && scopes.contains(scope);
    }
}
