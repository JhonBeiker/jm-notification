package com.jmcode.notification.mcp.tool;

import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Utilidades para leer y validar argumentos JSON en los tools MCP.
 */
public final class McpArgs {

    private McpArgs() {
    }

    public static String requiredString(JsonNode args, String field) {
        String value = optionalString(args, field);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing required argument: " + field);
        }
        return value;
    }

    public static String optionalString(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (!node.isString()) {
            throw new IllegalArgumentException("Argument '" + field + "' must be a string");
        }
        return node.asString();
    }

    public static Long requiredLong(JsonNode args, String field) {
        Long value = optionalLong(args, field);
        if (value == null) {
            throw new IllegalArgumentException("Missing required argument: " + field);
        }
        return value;
    }

    public static Long optionalLong(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (!node.isIntegralNumber()) {
            throw new IllegalArgumentException("Argument '" + field + "' must be an integer");
        }
        return node.longValue();
    }

    public static Integer optionalInt(JsonNode args, String field) {
        Long val = optionalLong(args, field);
        return val == null ? null : val.intValue();
    }

    public static int optionalInt(JsonNode args, String field, int defaultValue) {
        Integer val = optionalInt(args, field);
        return val == null ? defaultValue : val;
    }

    public static Boolean optionalBoolean(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (!node.isBoolean()) {
            throw new IllegalArgumentException("Argument '" + field + "' must be a boolean");
        }
        return node.booleanValue();
    }

    public static boolean optionalBoolean(JsonNode args, String field, boolean defaultValue) {
        Boolean val = optionalBoolean(args, field);
        return val == null ? defaultValue : val;
    }

    public static Instant optionalInstant(JsonNode args, String field) {
        String raw = optionalString(args, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(raw.trim());
        } catch (Exception ex) {
            throw new IllegalArgumentException("Argument '" + field + "' must be an ISO-8601 instant");
        }
    }

    public static <E extends Enum<E>> E optionalEnum(JsonNode args, String field, Class<E> enumType) {
        String raw = optionalString(args, field);
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Enum.valueOf(enumType, raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid value for '" + field + "': " + raw);
        }
    }

    public static <E extends Enum<E>> E requiredEnum(JsonNode args, String field, Class<E> enumType) {
        E value = optionalEnum(args, field, enumType);
        if (value == null) {
            throw new IllegalArgumentException("Missing required argument: " + field);
        }
        return value;
    }

    public static List<String> optionalStringList(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (!node.isArray()) {
            throw new IllegalArgumentException("Argument '" + field + "' must be an array of strings");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isString()) {
                throw new IllegalArgumentException("All elements in '" + field + "' must be strings");
            }
            result.add(item.asString());
        }
        return result;
    }

    public static Map<String, Object> optionalObjectMap(JsonNode args, String field) {
        if (args == null || !args.has(field) || args.get(field).isNull()) {
            return null;
        }
        JsonNode node = args.get(field);
        if (!node.isObject()) {
            throw new IllegalArgumentException("Argument '" + field + "' must be a JSON object");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        node.properties().forEach(entry -> result.put(entry.getKey(), toJavaValue(entry.getValue())));
        return result;
    }

    public static Map<String, String> optionalStringMap(JsonNode args, String field) {
        Map<String, Object> raw = optionalObjectMap(args, field);
        if (raw == null) {
            return null;
        }
        Map<String, String> result = new LinkedHashMap<>();
        raw.forEach((k, v) -> result.put(k, v == null ? null : String.valueOf(v)));
        return result;
    }

    private static Object toJavaValue(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        if (node.isIntegralNumber()) {
            return node.longValue();
        }
        if (node.isFloatingPointNumber()) {
            return node.doubleValue();
        }
        if (node.isArray()) {
            List<Object> list = new ArrayList<>();
            node.forEach(item -> list.add(toJavaValue(item)));
            return list;
        }
        if (node.isObject()) {
            Map<String, Object> map = new LinkedHashMap<>();
            node.properties().forEach(entry -> map.put(entry.getKey(), toJavaValue(entry.getValue())));
            return map;
        }
        return node.toString();
    }

    public static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("type", "object");
        map.put("properties", properties == null ? Map.of() : properties);
        if (required != null && !required.isEmpty()) {
            map.put("required", required);
        }
        map.put("additionalProperties", false);
        return map;
    }

    public static Map<String, Object> prop(String type, String description) {
        return Map.of("type", type, "description", description);
    }

    public static Map<String, Object> enumProp(List<String> values, String description) {
        return Map.of("type", "string", "enum", values, "description", description);
    }
}
