package com.jmcode.notification.mcp.dto;

import com.jmcode.notification.mcp.entity.McpApiKey;
import com.jmcode.notification.mcp.model.McpScope;

import java.time.Instant;
import java.util.List;

public record McpApiKeyResponseDto(
        Long id,
        Long companyId,
        String companyCode,
        String name,
        String description,
        String keyPrefix,
        List<McpScope> scopes,
        boolean active,
        Instant expiresAt,
        Instant lastUsedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static McpApiKeyResponseDto from(McpApiKey entity) {
        return new McpApiKeyResponseDto(
                entity.getId(),
                entity.getCompany() == null ? null : entity.getCompany().getId(),
                entity.getCompany() == null ? null : entity.getCompany().getCode(),
                entity.getName(),
                entity.getDescription(),
                entity.getKeyPrefix(),
                entity.getScopeSet().stream().sorted().toList(),
                entity.isActive(),
                entity.getExpiresAt(),
                entity.getLastUsedAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
