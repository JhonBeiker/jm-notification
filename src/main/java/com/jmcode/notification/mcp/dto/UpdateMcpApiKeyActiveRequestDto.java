package com.jmcode.notification.mcp.dto;

import jakarta.validation.constraints.NotNull;

public record UpdateMcpApiKeyActiveRequestDto(
        @NotNull Boolean active
) {
}
