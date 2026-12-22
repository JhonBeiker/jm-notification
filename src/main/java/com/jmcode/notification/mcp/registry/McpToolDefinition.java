package com.jmcode.notification.mcp.registry;

import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.model.McpScope;
import tools.jackson.databind.JsonNode;

import java.util.Map;
import java.util.function.BiFunction;

public record McpToolDefinition(
        String name,
        String description,
        Map<String, Object> inputSchema,
        McpScope requiredScope,
        boolean requiresGlobal,
        BiFunction<JsonNode, McpPrincipal, Object> handler
) implements McpTool {

    public McpToolDefinition(
            String name,
            String description,
            Map<String, Object> inputSchema,
            McpScope requiredScope,
            BiFunction<JsonNode, McpPrincipal, Object> handler
    ) {
        this(name, description, inputSchema, requiredScope, false, handler);
    }

    @Override
    public Object execute(JsonNode arguments, McpPrincipal principal) {
        return handler.apply(arguments, principal);
    }
}
