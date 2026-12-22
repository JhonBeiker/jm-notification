package com.jmcode.notification.mcp.tool;

import com.jmcode.notification.channel.ChannelType;
import com.jmcode.notification.channel.NotificationResult;
import com.jmcode.notification.channel.NotificationStatus;
import com.jmcode.notification.common.web.PageResponseDto;
import com.jmcode.notification.dispatch.dto.NotificationLogFilter;
import com.jmcode.notification.dispatch.dto.NotificationLogResponseDto;
import com.jmcode.notification.dispatch.dto.NotificationRequestDto;
import com.jmcode.notification.dispatch.dto.NotificationResponseDto;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.dispatch.service.NotificationLogService;
import com.jmcode.notification.dispatch.service.NotificationQueueService;
import com.jmcode.notification.dispatch.service.NotificationService;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.registry.McpTool;
import com.jmcode.notification.mcp.registry.McpToolDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.Page;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Configuration
public class NotificationMcpTools {

    @Bean
    McpTool listChannelsTool(NotificationService notificationService) {
        return new McpToolDefinition(
                "list_channels",
                "Lists all notification channels and whether each channel is enabled.",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                (args, principal) -> notificationService.channelStatus()
        );
    }

    @Bean
    McpTool listNotificationsTool(NotificationLogService logService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("companyId", McpArgs.prop("integer", "Optional company ID filter (global keys only)."));
        props.put("channel", McpArgs.enumProp(List.of("EMAIL", "WHATSAPP", "TELEGRAM"), "Optional channel filter."));
        props.put("status", McpArgs.enumProp(
                List.of("QUEUED", "PROCESSING", "SENT", "FAILED", "SKIPPED"),
                "Optional delivery status filter."));
        props.put("recipient", McpArgs.prop("string", "Optional case-insensitive recipient substring filter."));
        props.put("clientCode", McpArgs.prop("string", "Optional account clientCode filter."));
        props.put("from", McpArgs.prop("string", "Optional ISO-8601 start timestamp (inclusive)."));
        props.put("until", McpArgs.prop("string", "Optional ISO-8601 end timestamp (inclusive)."));
        props.put("page", McpArgs.prop("integer", "Zero-based page index (default 0)."));
        props.put("size", McpArgs.prop("integer", "Page size 1..100 (default 20)."));

        return new McpToolDefinition(
                "list_notifications",
                "Queries paginated notification delivery history with optional filters.",
                McpArgs.schema(props, List.of()),
                McpScope.READ,
                (args, principal) -> {
                    NotificationLogFilter filter = new NotificationLogFilter(
                            McpArgs.optionalLong(args, "companyId"),
                            McpArgs.optionalEnum(args, "channel", ChannelType.class),
                            McpArgs.optionalEnum(args, "status", NotificationStatus.class),
                            McpArgs.optionalString(args, "recipient"),
                            McpArgs.optionalString(args, "clientCode"),
                            McpArgs.optionalInstant(args, "from"),
                            McpArgs.optionalInstant(args, "until")
                    );
                    int page = McpArgs.optionalInt(args, "page", 0);
                    int size = McpArgs.optionalInt(args, "size", NotificationLogService.DEFAULT_PAGE_SIZE);
                    Page<NotificationLog> result = logService.list(filter, page, size);
                    return PageResponseDto.from(result.map(NotificationLogResponseDto::from));
                }
        );
    }

    @Bean
    McpTool getNotificationTool(NotificationLogService logService) {
        return new McpToolDefinition(
                "get_notification",
                "Gets details of a single notification log entry by ID.",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Notification ID.")), List.of("id")),
                McpScope.READ,
                (args, principal) -> NotificationLogResponseDto.from(
                        logService.getById(McpArgs.requiredLong(args, "id")))
        );
    }

    @Bean
    McpTool getNotificationStatsTool(NotificationLogService logService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("companyId", McpArgs.prop("integer", "Optional company ID filter (global keys only)."));
        props.put("from", McpArgs.prop("string", "Optional ISO-8601 start timestamp."));
        props.put("until", McpArgs.prop("string", "Optional ISO-8601 end timestamp."));

        return new McpToolDefinition(
                "get_notification_stats",
                "Returns aggregated notification counts grouped by status and channel.",
                McpArgs.schema(props, List.of()),
                McpScope.READ,
                (args, principal) -> {
                    Long companyId = McpArgs.optionalLong(args, "companyId");
                    Instant from = McpArgs.optionalInstant(args, "from");
                    Instant until = McpArgs.optionalInstant(args, "until");
                    return logService.stats(companyId, from, until);
                }
        );
    }

    @Bean
    McpTool sendNotificationTool(
            NotificationService notificationService,
            NotificationQueueService queueService
    ) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("channel", McpArgs.enumProp(List.of("EMAIL", "WHATSAPP", "TELEGRAM"), "Delivery channel."));
        props.put("to", McpArgs.prop("string", "Recipient (email, phone, Telegram chat_id or externalUserId)."));
        props.put("subject", McpArgs.prop("string", "Optional subject (used by EMAIL)."));
        props.put("message", McpArgs.prop("string", "Message body (or fallback when using a template)."));
        props.put("clientCode", McpArgs.prop("string", "Optional account/bot/device clientCode."));
        props.put("templateName", McpArgs.prop("string", "Optional email template name."));
        props.put("variables", Map.of(
                "type", "object",
                "description", "Optional template variables map.",
                "additionalProperties", Map.of("type", "string")
        ));
        props.put("metadata", Map.of(
                "type", "object",
                "description", "Optional channel metadata map.",
                "additionalProperties", Map.of("type", "string")
        ));
        props.put("async", McpArgs.prop("boolean", "If true, enqueues for async delivery with retries (default false)."));
        props.put("idempotencyKey", McpArgs.prop("string", "Optional Idempotency-Key to prevent duplicate sends."));

        return new McpToolDefinition(
                "send_notification",
                "Sends a notification synchronously or enqueues it asynchronously (requires SEND scope).",
                McpArgs.schema(props, List.of("channel", "to", "message")),
                McpScope.SEND,
                (args, principal) -> {
                    NotificationRequestDto dto = new NotificationRequestDto(
                            McpArgs.requiredEnum(args, "channel", ChannelType.class),
                            McpArgs.requiredString(args, "to"),
                            McpArgs.optionalString(args, "subject"),
                            McpArgs.requiredString(args, "message"),
                            McpArgs.optionalString(args, "clientCode"),
                            McpArgs.optionalStringMap(args, "metadata"),
                            McpArgs.optionalString(args, "templateName"),
                            McpArgs.optionalStringMap(args, "variables"),
                            null
                    );
                    boolean async = McpArgs.optionalBoolean(args, "async", false);
                    String idempotencyKey = McpArgs.optionalString(args, "idempotencyKey");
                    if (async) {
                        NotificationLog queued = queueService.enqueue(dto.toDomain(), idempotencyKey);
                        return NotificationResponseDto.from(queued);
                    }
                    NotificationResult result = notificationService.send(dto, idempotencyKey);
                    return NotificationResponseDto.from(result);
                }
        );
    }

    @Bean
    McpTool retryNotificationTool(NotificationQueueService queueService) {
        return new McpToolDefinition(
                "retry_notification",
                "Re-enqueues a FAILED notification that has a stored payload (requires SEND scope).",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Notification ID to retry.")), List.of("id")),
                McpScope.SEND,
                (args, principal) -> NotificationResponseDto.from(
                        queueService.retry(McpArgs.requiredLong(args, "id")))
        );
    }
}
