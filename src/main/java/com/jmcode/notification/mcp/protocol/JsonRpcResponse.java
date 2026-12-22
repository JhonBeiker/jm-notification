package com.jmcode.notification.mcp.protocol;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record JsonRpcResponse(
        String jsonrpc,
        JsonNode id,
        Object result,
        JsonRpcError error
) {
    public static JsonRpcResponse ok(JsonNode id, Object result) {
        return new JsonRpcResponse("2.0", id, result, null);
    }

    public static JsonRpcResponse error(JsonNode id, int code, String message) {
        return new JsonRpcResponse("2.0", id, null, JsonRpcError.of(code, message));
    }
}
