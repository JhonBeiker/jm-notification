package com.jmcode.notification.mcp.security;

import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.mcp.entity.McpApiKey;
import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.repository.McpApiKeyRepository;
import com.jmcode.notification.mcp.service.McpApiKeyService;
import com.jmcode.notification.mcp.service.McpKeyGenerator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;

/**
 * Autentica peticiones MCP mediante {@code Authorization: Bearer jmm_...} o {@code X-Mcp-Key}.
 * Valida hash SHA-256, estado activo, expiración y que la empresa asociada (si existe) esté activa.
 */
public class McpAuthFilter extends OncePerRequestFilter {

    public static final String AUTHORIZATION_HEADER = "Authorization";
    public static final String BEARER_PREFIX = "Bearer ";
    public static final String MCP_KEY_HEADER = "X-Mcp-Key";
    public static final String MCP_CLIENT_AUTHORITY = "ROLE_MCP_CLIENT";

    private final McpApiKeyRepository repository;
    private final McpKeyGenerator keyGenerator;
    private final McpApiKeyService mcpApiKeyService;

    public McpAuthFilter(
            McpApiKeyRepository repository,
            McpKeyGenerator keyGenerator,
            McpApiKeyService mcpApiKeyService
    ) {
        this.repository = repository;
        this.keyGenerator = keyGenerator;
        this.mcpApiKeyService = mcpApiKeyService;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (SecurityContextHolder.getContext().getAuthentication() == null) {
            String token = extractToken(request);
            if (token != null && !token.isBlank()) {
                Instant now = Instant.now();
                repository.findByKeyHash(keyGenerator.hash(token))
                        .filter(McpApiKey::isActive)
                        .filter(key -> !key.isExpired(now))
                        .filter(key -> key.getCompany() == null || key.getCompany().isActive())
                        .ifPresent(this::authenticate);
            }
        }
        chain.doFilter(request, response);
    }

    private String extractToken(HttpServletRequest request) {
        String custom = request.getHeader(MCP_KEY_HEADER);
        if (custom != null && !custom.isBlank()) {
            return custom.trim();
        }
        String auth = request.getHeader(AUTHORIZATION_HEADER);
        if (auth != null && auth.startsWith(BEARER_PREFIX)) {
            String candidate = auth.substring(BEARER_PREFIX.length()).trim();
            if (candidate.startsWith(McpKeyGenerator.PREFIX)) {
                return candidate;
            }
        }
        return null;
    }

    private void authenticate(McpApiKey key) {
        Company company = key.getCompany();
        McpPrincipal principal = new McpPrincipal(
                key.getId(),
                key.getKeyPrefix(),
                company == null ? null : company.getId(),
                company == null ? null : company.getCode(),
                key.getScopeSet()
        );
        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority(MCP_CLIENT_AUTHORITY))
        );
        SecurityContextHolder.getContext().setAuthentication(auth);
        mcpApiKeyService.touchLastUsedDebounced(key.getId());
    }
}
