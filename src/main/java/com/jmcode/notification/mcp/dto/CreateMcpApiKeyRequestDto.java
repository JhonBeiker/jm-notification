package com.jmcode.notification.mcp.dto;

import com.jmcode.notification.mcp.model.McpScope;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.Set;

public record CreateMcpApiKeyRequestDto(
        @NotBlank @Size(max = 128) String name,
        @Size(max = 255) String description,
        /**
         * Empresa dueña de la clave MCP. Para ADMIN se ignora y se usa su empresa.
         * Para SUPER_ADMIN puede omitirse ({@code null}) para crear una clave global.
         */
        Long companyId,
        @NotEmpty Set<McpScope> scopes,
        Instant expiresAt
) {
}
