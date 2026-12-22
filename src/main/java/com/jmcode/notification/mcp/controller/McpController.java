package com.jmcode.notification.mcp.controller;

import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.mcp.model.McpPrincipal;
import com.jmcode.notification.mcp.protocol.JsonRpcError;
import com.jmcode.notification.mcp.protocol.JsonRpcRequest;
import com.jmcode.notification.mcp.protocol.JsonRpcResponse;
import com.jmcode.notification.mcp.protocol.McpToolResult;
import com.jmcode.notification.mcp.registry.McpToolRegistry;
import io.swagger.v3.oas.annotations.Hidden;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.Map;

/**
 * Endpoint MCP Streamable HTTP (stateless, JSON-RPC 2.0) en {@code /mcp}.
 * Protegido por {@code McpAuthFilter} ({@code ROLE_MCP_CLIENT}).
 */
@Hidden
@RestController
@RequestMapping("/mcp")
@RequiredArgsConstructor
public class McpController {

    public static final String PROTOCOL_VERSION = "2025-03-26";
    private static final String SERVER_NAME = "jm-notification";
    private static final String SERVER_VERSION = "1.0.0";

    private final NotificationProperties properties;
    private final McpToolRegistry toolRegistry;
    private final ObjectMapper objectMapper;

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<?> handlePost(
            @RequestBody(required = false) String rawBody,
            @AuthenticationPrincipal McpPrincipal principal
    ) {
        if (!properties.mcp().enabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(JsonRpcResponse.error(null, JsonRpcError.INTERNAL_ERROR, "MCP server is disabled"));
        }
        if (rawBody == null || rawBody.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(JsonRpcResponse.error(null, JsonRpcError.INVALID_REQUEST, "Empty JSON-RPC request"));
        }

        JsonRpcRequest rpc;
        try {
            rpc = objectMapper.readValue(rawBody, JsonRpcRequest.class);
        } catch (Exception ex) {
            return ResponseEntity.badRequest()
                    .body(JsonRpcResponse.error(null, JsonRpcError.PARSE_ERROR, "Invalid JSON payload"));
        }

        if (rpc == null || !"2.0".equals(rpc.jsonrpc()) || rpc.method() == null || rpc.method().isBlank()) {
            return ResponseEntity.badRequest()
                    .body(JsonRpcResponse.error(rpc == null ? null : rpc.id(),
                            JsonRpcError.INVALID_REQUEST, "Invalid JSON-RPC 2.0 request"));
        }

        return switch (rpc.method()) {
            case "initialize" -> ResponseEntity.ok(JsonRpcResponse.ok(rpc.id(), Map.of(
                    "protocolVersion", PROTOCOL_VERSION,
                    "capabilities", Map.of("tools", Map.of("listChanged", false)),
                    "serverInfo", Map.of("name", SERVER_NAME, "version", SERVER_VERSION)
            )));
            case "notifications/initialized", "notifications/cancelled" ->
                    ResponseEntity.status(HttpStatus.ACCEPTED).build();
            case "ping" -> ResponseEntity.ok(JsonRpcResponse.ok(rpc.id(), Map.of()));
            case "tools/list" -> ResponseEntity.ok(JsonRpcResponse.ok(rpc.id(), Map.of(
                    "tools", toolRegistry.listAllowedDescriptors(principal)
            )));
            case "tools/call" -> handleToolCall(rpc, principal);
            default -> ResponseEntity.ok(JsonRpcResponse.error(
                    rpc.id(), JsonRpcError.METHOD_NOT_FOUND, "Method not found: " + rpc.method()));
        };
    }

    @GetMapping
    public ResponseEntity<Void> handleGet() {
        if (!properties.mcp().enabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).build();
    }

    @DeleteMapping
    public ResponseEntity<Void> handleDelete() {
        if (!properties.mcp().enabled()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<JsonRpcResponse> handleToolCall(JsonRpcRequest rpc, McpPrincipal principal) {
        JsonNode params = rpc.params();
        if (params == null || !params.isObject()) {
            return ResponseEntity.ok(JsonRpcResponse.error(
                    rpc.id(), JsonRpcError.INVALID_PARAMS, "Missing params object for tools/call"));
        }
        JsonNode nameNode = params.get("name");
        if (nameNode == null || !nameNode.isString() || nameNode.asString().isBlank()) {
            return ResponseEntity.ok(JsonRpcResponse.error(
                    rpc.id(), JsonRpcError.INVALID_PARAMS, "Missing required string param 'name'"));
        }
        String toolName = nameNode.asString();
        if (!toolRegistry.exists(toolName)) {
            return ResponseEntity.ok(JsonRpcResponse.error(
                    rpc.id(), JsonRpcError.METHOD_NOT_FOUND, "Unknown tool: " + toolName));
        }
        JsonNode arguments = params.get("arguments");
        if (arguments != null && !arguments.isNull() && !arguments.isObject()) {
            return ResponseEntity.ok(JsonRpcResponse.error(
                    rpc.id(), JsonRpcError.INVALID_PARAMS, "'arguments' must be a JSON object"));
        }
        McpToolResult result = toolRegistry.call(toolName, arguments, principal);
        return ResponseEntity.ok(JsonRpcResponse.ok(rpc.id(), result));
    }
}
