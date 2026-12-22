package com.jmcode.notification.mcp.registry;

import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.protocol.McpToolResult;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpToolRegistryTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("Rechaza nombres duplicados al registrar tools")
    void rejectsDuplicateToolNames() {
        McpTool a = new McpToolDefinition("dup", "a", Map.of(), McpScope.READ, (args, p) -> "ok");
        McpTool b = new McpToolDefinition("dup", "b", Map.of(), McpScope.READ, (args, p) -> "ok");

        assertThatThrownBy(() -> new McpToolRegistry(List.of(a, b), objectMapper))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate MCP tool name");
    }

    @Test
    @DisplayName("Filtra tools/list segun scopes y ambito global/empresa")
    void filtersToolsByScopeAndGlobalFlag() {
        McpTool readTool = new McpToolDefinition("read_t", "r", Map.of(), McpScope.READ, false, (a, p) -> "r");
        McpTool writeTool = new McpToolDefinition("write_t", "w", Map.of(), McpScope.WRITE, false, (a, p) -> "w");
        McpTool globalTool = new McpToolDefinition("global_t", "g", Map.of(), McpScope.READ, true, (a, p) -> "g");
        McpToolRegistry registry = new McpToolRegistry(List.of(readTool, writeTool, globalTool), objectMapper);

        McpPrincipal companyReadOnly = new McpPrincipal(1L, "jmm_12345678", 10L, "acme", Set.of(McpScope.READ));
        assertThat(registry.listAllowedDescriptors(companyReadOnly))
                .extracting(m -> m.get("name"))
                .containsExactly("read_t");

        McpPrincipal globalAdmin = new McpPrincipal(2L, "jmm_87654321", null, null, Set.of(McpScope.READ, McpScope.WRITE));
        assertThat(registry.listAllowedDescriptors(globalAdmin))
                .extracting(m -> m.get("name"))
                .containsExactly("global_t", "read_t", "write_t");
    }

    @Test
    @DisplayName("Bloquea invocacion sin scope suficiente y mapea errores de dominio a isError=true")
    void enforcesScopeAndMapsErrors() {
        McpTool writeTool = new McpToolDefinition("write_t", "w", Map.of(), McpScope.WRITE, false, (a, p) -> "ok");
        McpTool failingTool = new McpToolDefinition("fail_t", "f", Map.of(), McpScope.READ, false, (a, p) -> {
            throw new EntityNotFoundException("Template not found");
        });
        McpToolRegistry registry = new McpToolRegistry(List.of(writeTool, failingTool), objectMapper);
        McpPrincipal readOnly = new McpPrincipal(1L, "jmm_12345678", 10L, "acme", Set.of(McpScope.READ));

        McpToolResult denied = registry.call("write_t", null, readOnly);
        assertThat(denied.isError()).isTrue();
        assertThat(denied.content().getFirst().text()).contains("WRITE");

        McpToolResult notFound = registry.call("fail_t", null, readOnly);
        assertThat(notFound.isError()).isTrue();
        assertThat(notFound.content().getFirst().text()).contains("Template not found");
    }
}
