package com.jmcode.notification.mcp.tool;

import com.jmcode.notification.dispatch.service.NotificationService;
import com.jmcode.notification.email.dto.EmailTemplateResponseDto;
import com.jmcode.notification.email.entity.EmailTemplate;
import com.jmcode.notification.email.service.EmailTemplateRenderer;
import com.jmcode.notification.email.service.EmailTemplateService;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.registry.McpTool;
import com.jmcode.notification.mcp.registry.McpToolDefinition;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.service.SyncPushService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Configuration
public class EmailTemplateMcpTools {

    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\{\\s*([\\w.-]+)\\s*}}");

    @Bean
    McpTool getMcpContextTool(NotificationService notificationService, SyncPushService syncPushService) {
        return new McpToolDefinition(
                "get_mcp_context",
                "Returns the authenticated MCP key context: company scope, granted scopes, enabled channels, and Stage->Prod sync status.",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                (args, principal) -> {
                    Map<String, Object> ctx = new LinkedHashMap<>();
                    ctx.put("keyPrefix", principal.keyPrefix());
                    ctx.put("global", principal.isGlobal());
                    ctx.put("companyId", principal.companyId());
                    ctx.put("companyCode", principal.companyCode());
                    ctx.put("scopes", principal.scopes().stream().sorted().map(Enum::name).toList());
                    ctx.put("channels", notificationService.channelStatus());
                    ctx.put("sync", syncPushService.getStatus());
                    return ctx;
                }
        );
    }

    @Bean
    McpTool listEmailTemplatesTool(EmailTemplateService emailTemplateService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("companyId", McpArgs.prop("integer", "Optional company ID filter (global keys only)."));
        props.put("active", McpArgs.prop("boolean", "Optional filter by active status."));
        props.put("search", McpArgs.prop("string", "Optional case-insensitive substring match on name or subject."));

        return new McpToolDefinition(
                "list_email_templates",
                "Lists email templates accessible to this MCP key.",
                McpArgs.schema(props, List.of()),
                McpScope.READ,
                (args, principal) -> {
                    Long companyId = McpArgs.optionalLong(args, "companyId");
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    String search = McpArgs.optionalString(args, "search");
                    String needle = search == null || search.isBlank() ? null : search.trim().toLowerCase(Locale.ROOT);

                    return emailTemplateService.listAll().stream()
                            .filter(t -> companyId == null || !principal.isGlobal()
                                    || (t.getCompany() != null && companyId.equals(t.getCompany().getId())))
                            .filter(t -> active == null || t.isActive() == active)
                            .filter(t -> needle == null
                                    || (t.getName() != null && t.getName().toLowerCase(Locale.ROOT).contains(needle))
                                    || (t.getSubject() != null && t.getSubject().toLowerCase(Locale.ROOT).contains(needle)))
                            .map(EmailTemplateResponseDto::from)
                            .toList();
                }
        );
    }

    @Bean
    McpTool getEmailTemplateTool(EmailTemplateService emailTemplateService) {
        return new McpToolDefinition(
                "get_email_template",
                "Gets full details of an email template by ID, including subject, content, contentType, variables, and lastSyncedAt.",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Email template ID.")), List.of("id")),
                McpScope.READ,
                (args, principal) -> EmailTemplateResponseDto.from(
                        emailTemplateService.getById(McpArgs.requiredLong(args, "id")))
        );
    }

    @Bean
    McpTool createEmailTemplateTool(EmailTemplateService emailTemplateService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("name", McpArgs.prop("string", "Unique template name within the company (e.g. welcome-email)."));
        props.put("subject", McpArgs.prop("string", "Email subject line; supports {{variable}} placeholders."));
        props.put("content", McpArgs.prop("string", "Email body (HTML or plain text); supports {{variable}} placeholders."));
        props.put("contentType", McpArgs.enumProp(List.of("html", "text"), "Optional content type (auto-detected if omitted)."));
        props.put("variables", McpArgs.prop("string", "Optional comma-separated documentation of expected variables."));
        props.put("active", McpArgs.prop("boolean", "Whether the template is active (default true)."));
        props.put("companyId", McpArgs.prop("integer", "Target company ID (global keys only; company-scoped keys use their own)."));

        return new McpToolDefinition(
                "create_email_template",
                "Creates a new email template with optional {{variable}} placeholders.",
                McpArgs.schema(props, List.of("name", "subject", "content")),
                McpScope.WRITE,
                (args, principal) -> {
                    EmailTemplate template = new EmailTemplate();
                    template.setName(McpArgs.requiredString(args, "name").trim());
                    template.setSubject(McpArgs.requiredString(args, "subject").trim());
                    template.setContent(McpArgs.requiredString(args, "content"));
                    String contentType = McpArgs.optionalString(args, "contentType");
                    if (contentType != null && !contentType.isBlank()) {
                        template.setContentType(contentType.trim().toLowerCase(Locale.ROOT));
                    }
                    template.setVariables(McpArgs.optionalString(args, "variables"));
                    template.setActive(McpArgs.optionalBoolean(args, "active", true));
                    Long companyId = McpArgs.optionalLong(args, "companyId");
                    return EmailTemplateResponseDto.from(emailTemplateService.save(template, companyId));
                }
        );
    }

    @Bean
    McpTool updateEmailTemplateTool(EmailTemplateService emailTemplateService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "ID of the email template to update."));
        props.put("name", McpArgs.prop("string", "New template name (optional; keeps current if omitted)."));
        props.put("subject", McpArgs.prop("string", "New subject line (optional)."));
        props.put("content", McpArgs.prop("string", "New template body (optional)."));
        props.put("contentType", McpArgs.enumProp(List.of("html", "text"), "New content type (optional)."));
        props.put("variables", McpArgs.prop("string", "New variables description (optional)."));
        props.put("active", McpArgs.prop("boolean", "Active flag (optional)."));

        return new McpToolDefinition(
                "update_email_template",
                "Updates fields of an existing email template (partial update supported).",
                McpArgs.schema(props, List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    EmailTemplate existing = emailTemplateService.getById(McpArgs.requiredLong(args, "id"));
                    String name = McpArgs.optionalString(args, "name");
                    if (name != null && !name.isBlank()) {
                        existing.setName(name.trim());
                    }
                    String subject = McpArgs.optionalString(args, "subject");
                    if (subject != null && !subject.isBlank()) {
                        existing.setSubject(subject.trim());
                    }
                    String content = McpArgs.optionalString(args, "content");
                    if (content != null) {
                        existing.setContent(content);
                    }
                    String contentType = McpArgs.optionalString(args, "contentType");
                    if (contentType != null && !contentType.isBlank()) {
                        existing.setContentType(contentType.trim().toLowerCase(Locale.ROOT));
                    }
                    if (args != null && args.has("variables")) {
                        existing.setVariables(McpArgs.optionalString(args, "variables"));
                    }
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    if (active != null) {
                        existing.setActive(active);
                    }
                    Long ownerId = existing.getCompany() == null ? null : existing.getCompany().getId();
                    return EmailTemplateResponseDto.from(emailTemplateService.save(existing, ownerId));
                }
        );
    }

    @Bean
    McpTool deleteEmailTemplateTool(EmailTemplateService emailTemplateService) {
        return new McpToolDefinition(
                "delete_email_template",
                "Deletes an email template by ID.",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Email template ID to delete.")), List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    Long id = McpArgs.requiredLong(args, "id");
                    emailTemplateService.delete(id);
                    return Map.of("deleted", true, "id", id);
                }
        );
    }

    @Bean
    McpTool previewEmailTemplateTool(
            EmailTemplateService emailTemplateService,
            EmailTemplateRenderer renderer
    ) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "Email template ID to preview."));
        props.put("variables", Map.of(
                "type", "object",
                "description", "Key-value map of placeholder values to substitute (e.g. {\"name\": \"Ana\"}).",
                "additionalProperties", Map.of("type", "string")
        ));

        return new McpToolDefinition(
                "preview_email_template",
                "Renders an email template's subject and content with sample variables and reports any unresolved placeholders.",
                McpArgs.schema(props, List.of("id")),
                McpScope.READ,
                (args, principal) -> {
                    EmailTemplate template = emailTemplateService.getById(McpArgs.requiredLong(args, "id"));
                    Map<String, String> variables = McpArgs.optionalStringMap(args, "variables");
                    String renderedSubject = renderer.render(template.getSubject(), variables);
                    String renderedContent = renderer.render(template.getContent(), variables);

                    Set<String> unresolved = new LinkedHashSet<>();
                    collectPlaceholders(renderedSubject, unresolved);
                    collectPlaceholders(renderedContent, unresolved);

                    Map<String, Object> response = new LinkedHashMap<>();
                    response.put("id", template.getId());
                    response.put("name", template.getName());
                    response.put("contentType", template.getContentType());
                    response.put("renderedSubject", renderedSubject);
                    response.put("renderedContent", renderedContent);
                    response.put("unresolvedPlaceholders", new ArrayList<>(unresolved));
                    return response;
                }
        );
    }

    @Bean
    McpTool syncEmailTemplateToProdTool(SyncPushService syncPushService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "Email template ID to push to Production."));
        props.put("conflictStrategy", McpArgs.enumProp(
                List.of("UPSERT", "SKIP", "FAIL"),
                "Conflict strategy in destination environment (default UPSERT)."));
        props.put("dryRun", McpArgs.prop("boolean", "If true (default), simulates sync without modifying Production."));

        return new McpToolDefinition(
                "sync_email_template_to_prod",
                "Pushes an email template from Stage to Production (defaults to dryRun=true for safety).",
                McpArgs.schema(props, List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    Long id = McpArgs.requiredLong(args, "id");
                    ConflictStrategy strategy = McpArgs.optionalEnum(args, "conflictStrategy", ConflictStrategy.class);
                    boolean dryRun = McpArgs.optionalBoolean(args, "dryRun", true);
                    return syncPushService.pushEmailTemplate(id, strategy, dryRun);
                }
        );
    }

    private static void collectPlaceholders(String text, Set<String> out) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(text);
        while (matcher.find()) {
            out.add(matcher.group(1));
        }
    }
}
