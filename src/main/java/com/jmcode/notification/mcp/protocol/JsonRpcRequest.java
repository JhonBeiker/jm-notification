package com.jmcode.notification.mcp.protocol;

import tools.jackson.databind.JsonNode;

public record JsonRpcRequest(
        String jsonrpc,
        JsonNode id,
        String method,
        JsonNode params
) {
    public boolean isNotification() {
        return id == null || id.isNull();
    }
}
