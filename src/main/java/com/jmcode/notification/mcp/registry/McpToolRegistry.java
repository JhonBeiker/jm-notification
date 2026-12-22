package com.jmcode.notification.mcp.registry;

import com.jmcode.notification.common.exception.ChannelNotFoundException;
import com.jmcode.notification.common.exception.ConflictException;
import com.jmcode.notification.common.exception.NotificationSendException;
import com.jmcode.notification.common.exception.SubscriberNotFoundException;
import com.jmcode.notification.common.exception.UpstreamServiceException;
import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.protocol.McpToolResult;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class McpToolRegistry {

    private static final Logger log = LoggerFactory.getLogger(McpToolRegistry.class);

    private final Map<String, McpTool> toolsByName;
    private final ObjectMapper objectMapper;

    public McpToolRegistry(List<McpTool> tools, ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        Map<String, McpTool> map = new LinkedHashMap<>();
        tools.stream()
                .sorted(Comparator.comparing(McpTool::name))
                .forEach(tool -> {
                    McpTool previous = map.put(tool.name(), tool);
                    if (previous != null) {
                        throw new IllegalStateException("Duplicate MCP tool name: " + tool.name());
                    }
                });
        this.toolsByName = Collections.unmodifiableMap(map);
    }

    public List<Map<String, Object>> listAllowedDescriptors(McpPrincipal principal) {
        return toolsByName.values().stream()
                .filter(tool -> isAllowed(tool, principal))
                .map(tool -> Map.<String, Object>of(
                        "name", tool.name(),
                        "description", tool.description(),
                        "inputSchema", tool.inputSchema()
                ))
                .toList();
    }

    public boolean exists(String name) {
        return name != null && toolsByName.containsKey(name);
    }

    public McpToolResult call(String name, JsonNode arguments, McpPrincipal principal) {
        McpTool tool = toolsByName.get(name);
        if (tool == null) {
            throw new IllegalArgumentException("Unknown MCP tool: " + name);
        }

        long startNanos = System.nanoTime();
        if (!isAllowed(tool, principal)) {
            logAudit(principal, name, "FORBIDDEN", startNanos);
            if (tool.requiresGlobal() && !principal.isGlobal()) {
                return McpToolResult.error("Access denied: tool '" + name + "' requires a global MCP key");
            }
            return McpToolResult.error("Access denied: tool '" + name + "' requires scope " + tool.requiredScope());
        }

        try {
            Object output = tool.execute(arguments, principal);
            logAudit(principal, name, "OK", startNanos);
            return output instanceof McpToolResult result
                    ? result
                    : McpToolResult.json(objectMapper, output);
        } catch (AccessDeniedException ex) {
            logAudit(principal, name, "FORBIDDEN", startNanos);
            return McpToolResult.error("Access denied: " + ex.getMessage());
        } catch (EntityNotFoundException | ChannelNotFoundException | SubscriberNotFoundException
                 | IllegalArgumentException | ConflictException | IllegalStateException
                 | UpstreamServiceException ex) {
            logAudit(principal, name, "ERROR", startNanos);
            return McpToolResult.error(ex.getMessage());
        } catch (NotificationSendException ex) {
            logAudit(principal, name, "SEND_FAILED", startNanos);
            return McpToolResult.error(ex.getMessage());
        } catch (DataIntegrityViolationException ex) {
            logAudit(principal, name, "CONFLICT", startNanos);
            return McpToolResult.error("The operation conflicts with existing data");
        } catch (Exception ex) {
            log.error("Unhandled error executing MCP tool '{}' for keyPrefix={} companyId={}",
                    name, principal.keyPrefix(), principal.companyId(), ex);
            logAudit(principal, name, "INTERNAL_ERROR", startNanos);
            return McpToolResult.error("Unexpected error executing tool '" + name + "'");
        }
    }

    private static boolean isAllowed(McpTool tool, McpPrincipal principal) {
        if (principal == null) {
            return false;
        }
        if (tool.requiresGlobal() && !principal.isGlobal()) {
            return false;
        }
        return principal.hasScope(tool.requiredScope());
    }

    private static void logAudit(McpPrincipal principal, String tool, String status, long startNanos) {
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000L;
        log.info("MCP tool call keyPrefix={} companyId={} tool={} status={} durationMs={}",
                principal.keyPrefix(), principal.companyId(), tool, status, durationMs);
    }
}
