package com.jmcode.notification.mcp.registry;

import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.model.McpScope;
import tools.jackson.databind.JsonNode;

import java.util.Map;

/**
 * Contrato SPI para cada tool expuesto por el servidor MCP.
 * Basta con declararlo {@code @Component}: {@link McpToolRegistry} los descubre y valida unicidad.
 */
public interface McpTool {

    String name();

    String description();

    Map<String, Object> inputSchema();

    McpScope requiredScope();

    default boolean requiresGlobal() {
        return false;
    }

    Object execute(JsonNode arguments, McpPrincipal principal);
}
