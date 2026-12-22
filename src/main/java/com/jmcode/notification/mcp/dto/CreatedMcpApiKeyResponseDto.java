package com.jmcode.notification.mcp.dto;

import com.jmcode.notification.mcp.entity.McpApiKey;

public record CreatedMcpApiKeyResponseDto(
        McpApiKeyResponseDto key,
        String apiKey,
        String mcpEndpointPath
) {
    public static CreatedMcpApiKeyResponseDto from(McpApiKey entity, String plainKey) {
        return new CreatedMcpApiKeyResponseDto(McpApiKeyResponseDto.from(entity), plainKey, "/mcp");
    }
}
