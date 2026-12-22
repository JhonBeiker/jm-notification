package com.jmcode.notification.mcp.protocol;

import tools.jackson.databind.ObjectMapper;

import java.util.List;

public record McpToolResult(
        List<ContentItem> content,
        boolean isError
) {
    public record ContentItem(String type, String text) {
    }

    public static McpToolResult text(String text) {
        return new McpToolResult(List.of(new ContentItem("text", text)), false);
    }

    public static McpToolResult json(ObjectMapper mapper, Object value) {
        String serialized = value instanceof String s ? s : mapper.writeValueAsString(value);
        return new McpToolResult(List.of(new ContentItem("text", serialized)), false);
    }

    public static McpToolResult error(String message) {
        return new McpToolResult(List.of(new ContentItem("text", message)), true);
    }
}
