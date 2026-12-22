package com.jmcode.notification.mcp.tool;

import com.jmcode.notification.company.dto.CompanyResponseDto;
import com.jmcode.notification.company.entity.Company;
import com.jmcode.notification.company.service.CompanyService;
import com.jmcode.notification.email.dto.EmailAccountResponseDto;
import com.jmcode.notification.email.entity.EmailAccount;
import com.jmcode.notification.email.service.EmailAccountService;
import com.jmcode.notification.mcp.model.McpScope;
import com.jmcode.notification.mcp.registry.McpTool;
import com.jmcode.notification.mcp.registry.McpToolDefinition;
import com.jmcode.notification.telegram.dto.TelegramBotAccountResponseDto;
import com.jmcode.notification.telegram.dto.TelegramSubscriberResponseDto;
import com.jmcode.notification.telegram.entity.TelegramBotAccount;
import com.jmcode.notification.telegram.service.TelegramBotAccountService;
import com.jmcode.notification.telegram.service.TelegramSubscriberService;
import com.jmcode.notification.whatsapp.dto.WhatsAppDeviceResponseDto;
import com.jmcode.notification.whatsapp.entity.WhatsAppDevice;
import com.jmcode.notification.whatsapp.service.WhatsAppDeviceService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Configuration
public class ChannelAndCompanyMcpTools {

    // --- Email Accounts ---

    @Bean
    McpTool listEmailAccountsTool(EmailAccountService emailAccountService) {
        return new McpToolDefinition(
                "list_email_accounts",
                "Lists SMTP email accounts accessible to this MCP key (passwords are never returned).",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                (args, principal) -> emailAccountService.listAll().stream()
                        .map(EmailAccountResponseDto::from)
                        .toList()
        );
    }

    @Bean
    McpTool getEmailAccountTool(EmailAccountService emailAccountService) {
        return new McpToolDefinition(
                "get_email_account",
                "Gets an SMTP email account by ID (password is never returned).",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Email account ID.")), List.of("id")),
                McpScope.READ,
                (args, principal) -> EmailAccountResponseDto.from(
                        emailAccountService.getById(McpArgs.requiredLong(args, "id")))
        );
    }

    @Bean
    McpTool createEmailAccountTool(EmailAccountService emailAccountService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("clientCode", McpArgs.prop("string", "Unique client code (e.g. acme-smtp)."));
        props.put("companyId", McpArgs.prop("integer", "Owner company ID (global keys only)."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("host", McpArgs.prop("string", "SMTP server host."));
        props.put("port", McpArgs.prop("integer", "SMTP port (default 587)."));
        props.put("username", McpArgs.prop("string", "SMTP username."));
        props.put("password", McpArgs.prop("string", "SMTP password (stored AES-GCM encrypted, never returned)."));
        props.put("fromAddress", McpArgs.prop("string", "Default sender email address."));
        props.put("fromName", McpArgs.prop("string", "Default sender display name."));
        props.put("replyTo", McpArgs.prop("string", "Optional Reply-To address."));
        props.put("protocol", McpArgs.prop("string", "Protocol (default smtp)."));
        props.put("auth", McpArgs.prop("boolean", "SMTP auth enabled (default true)."));
        props.put("starttlsEnable", McpArgs.prop("boolean", "Enable STARTTLS (default true)."));
        props.put("starttlsRequired", McpArgs.prop("boolean", "Require STARTTLS (default false)."));
        props.put("sslEnable", McpArgs.prop("boolean", "Enable SSL (default false)."));
        props.put("active", McpArgs.prop("boolean", "Account active flag (default true)."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only; default false)."));

        return new McpToolDefinition(
                "create_email_account",
                "Creates a new SMTP email account (password is encrypted at rest and never echoed back).",
                McpArgs.schema(props, List.of("clientCode", "host", "username", "password")),
                McpScope.WRITE,
                (args, principal) -> {
                    EmailAccount account = new EmailAccount();
                    account.setClientCode(McpArgs.requiredString(args, "clientCode").trim());
                    account.setName(McpArgs.optionalString(args, "name"));
                    account.setHost(McpArgs.requiredString(args, "host").trim());
                    account.setPort(McpArgs.optionalInt(args, "port", 587));
                    account.setUsername(McpArgs.requiredString(args, "username").trim());
                    account.setPassword(McpArgs.requiredString(args, "password"));
                    account.setFromAddress(McpArgs.optionalString(args, "fromAddress"));
                    account.setFromName(McpArgs.optionalString(args, "fromName"));
                    account.setReplyTo(McpArgs.optionalString(args, "replyTo"));
                    String protocol = McpArgs.optionalString(args, "protocol");
                    account.setProtocol(protocol == null || protocol.isBlank() ? "smtp" : protocol.trim());
                    account.setAuth(McpArgs.optionalBoolean(args, "auth", true));
                    account.setStarttlsEnable(McpArgs.optionalBoolean(args, "starttlsEnable", true));
                    account.setStarttlsRequired(McpArgs.optionalBoolean(args, "starttlsRequired", false));
                    account.setSslEnable(McpArgs.optionalBoolean(args, "sslEnable", false));
                    account.setActive(McpArgs.optionalBoolean(args, "active", true));
                    account.setDefault(McpArgs.optionalBoolean(args, "isDefault", false));
                    return EmailAccountResponseDto.from(
                            emailAccountService.save(account, McpArgs.optionalLong(args, "companyId")));
                }
        );
    }

    @Bean
    McpTool updateEmailAccountTool(EmailAccountService emailAccountService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "Email account ID to update."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("host", McpArgs.prop("string", "SMTP server host."));
        props.put("port", McpArgs.prop("integer", "SMTP port."));
        props.put("username", McpArgs.prop("string", "SMTP username."));
        props.put("password", McpArgs.prop("string", "New SMTP password (omit to keep current)."));
        props.put("fromAddress", McpArgs.prop("string", "Sender email address."));
        props.put("fromName", McpArgs.prop("string", "Sender display name."));
        props.put("replyTo", McpArgs.prop("string", "Reply-To address."));
        props.put("auth", McpArgs.prop("boolean", "SMTP auth enabled."));
        props.put("starttlsEnable", McpArgs.prop("boolean", "Enable STARTTLS."));
        props.put("starttlsRequired", McpArgs.prop("boolean", "Require STARTTLS."));
        props.put("sslEnable", McpArgs.prop("boolean", "Enable SSL."));
        props.put("active", McpArgs.prop("boolean", "Active flag."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only)."));

        return new McpToolDefinition(
                "update_email_account",
                "Updates an existing SMTP email account (partial update; omit password to keep existing).",
                McpArgs.schema(props, List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    EmailAccount existing = emailAccountService.getById(McpArgs.requiredLong(args, "id"));
                    if (args.has("name")) existing.setName(McpArgs.optionalString(args, "name"));
                    String host = McpArgs.optionalString(args, "host");
                    if (host != null && !host.isBlank()) existing.setHost(host.trim());
                    Integer port = McpArgs.optionalInt(args, "port");
                    if (port != null) existing.setPort(port);
                    String username = McpArgs.optionalString(args, "username");
                    if (username != null && !username.isBlank()) existing.setUsername(username.trim());
                    String password = McpArgs.optionalString(args, "password");
                    if (password != null && !password.isBlank()) existing.setPassword(password);
                    if (args.has("fromAddress")) existing.setFromAddress(McpArgs.optionalString(args, "fromAddress"));
                    if (args.has("fromName")) existing.setFromName(McpArgs.optionalString(args, "fromName"));
                    if (args.has("replyTo")) existing.setReplyTo(McpArgs.optionalString(args, "replyTo"));
                    Boolean auth = McpArgs.optionalBoolean(args, "auth");
                    if (auth != null) existing.setAuth(auth);
                    Boolean starttlsEnable = McpArgs.optionalBoolean(args, "starttlsEnable");
                    if (starttlsEnable != null) existing.setStarttlsEnable(starttlsEnable);
                    Boolean starttlsRequired = McpArgs.optionalBoolean(args, "starttlsRequired");
                    if (starttlsRequired != null) existing.setStarttlsRequired(starttlsRequired);
                    Boolean sslEnable = McpArgs.optionalBoolean(args, "sslEnable");
                    if (sslEnable != null) existing.setSslEnable(sslEnable);
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    if (active != null) existing.setActive(active);
                    Boolean isDefault = McpArgs.optionalBoolean(args, "isDefault");
                    if (isDefault != null) existing.setDefault(isDefault);
                    Long ownerId = existing.getCompany() == null ? null : existing.getCompany().getId();
                    return EmailAccountResponseDto.from(emailAccountService.save(existing, ownerId));
                }
        );
    }

    // --- Telegram Bots & Subscribers ---

    @Bean
    McpTool listTelegramBotsTool(TelegramBotAccountService botService) {
        return new McpToolDefinition(
                "list_telegram_bots",
                "Lists Telegram bot accounts accessible to this MCP key (bot tokens and webhook secrets are never returned).",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                (args, principal) -> botService.listAll().stream()
                        .map(TelegramBotAccountResponseDto::from)
                        .toList()
        );
    }

    @Bean
    McpTool createTelegramBotTool(TelegramBotAccountService botService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("clientCode", McpArgs.prop("string", "Unique client code for the bot."));
        props.put("companyId", McpArgs.prop("integer", "Owner company ID (global keys only)."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("botToken", McpArgs.prop("string", "Telegram BotFather token (never echoed back)."));
        props.put("apiUrl", McpArgs.prop("string", "Telegram API base URL (default https://api.telegram.org)."));
        props.put("webhookSecret", McpArgs.prop("string", "Optional webhook secret token."));
        props.put("webhookUrl", McpArgs.prop("string", "Optional public webhook URL."));
        props.put("webhookAutoRegister", McpArgs.prop("boolean", "Auto-register webhook (default false)."));
        props.put("requireActiveSubscriber", McpArgs.prop("boolean", "Require /start subscriber (default true)."));
        props.put("welcomeMessage", McpArgs.prop("string", "Optional /start welcome message."));
        props.put("goodbyeMessage", McpArgs.prop("string", "Optional /stop goodbye message."));
        props.put("active", McpArgs.prop("boolean", "Active flag (default true)."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only; default false)."));

        return new McpToolDefinition(
                "create_telegram_bot",
                "Creates a new Telegram bot account.",
                McpArgs.schema(props, List.of("clientCode", "botToken")),
                McpScope.WRITE,
                (args, principal) -> {
                    TelegramBotAccount bot = new TelegramBotAccount();
                    bot.setClientCode(McpArgs.requiredString(args, "clientCode").trim());
                    bot.setName(McpArgs.optionalString(args, "name"));
                    bot.setBotToken(McpArgs.requiredString(args, "botToken").trim());
                    String apiUrl = McpArgs.optionalString(args, "apiUrl");
                    bot.setApiUrl(apiUrl == null || apiUrl.isBlank() ? "https://api.telegram.org" : apiUrl.trim());
                    bot.setWebhookSecret(McpArgs.optionalString(args, "webhookSecret"));
                    bot.setWebhookUrl(McpArgs.optionalString(args, "webhookUrl"));
                    bot.setWebhookAutoRegister(McpArgs.optionalBoolean(args, "webhookAutoRegister", false));
                    bot.setRequireActiveSubscriber(McpArgs.optionalBoolean(args, "requireActiveSubscriber", true));
                    bot.setWelcomeMessage(McpArgs.optionalString(args, "welcomeMessage"));
                    bot.setGoodbyeMessage(McpArgs.optionalString(args, "goodbyeMessage"));
                    bot.setActive(McpArgs.optionalBoolean(args, "active", true));
                    bot.setDefault(McpArgs.optionalBoolean(args, "isDefault", false));
                    return TelegramBotAccountResponseDto.from(
                            botService.save(bot, McpArgs.optionalLong(args, "companyId")));
                }
        );
    }

    @Bean
    McpTool updateTelegramBotTool(TelegramBotAccountService botService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "Telegram bot account ID to update."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("botToken", McpArgs.prop("string", "New bot token (omit to keep current)."));
        props.put("webhookSecret", McpArgs.prop("string", "New webhook secret (omit to keep current)."));
        props.put("webhookUrl", McpArgs.prop("string", "Webhook URL."));
        props.put("webhookAutoRegister", McpArgs.prop("boolean", "Auto-register webhook."));
        props.put("requireActiveSubscriber", McpArgs.prop("boolean", "Require /start subscriber."));
        props.put("welcomeMessage", McpArgs.prop("string", "Welcome message."));
        props.put("goodbyeMessage", McpArgs.prop("string", "Goodbye message."));
        props.put("active", McpArgs.prop("boolean", "Active flag."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only)."));

        return new McpToolDefinition(
                "update_telegram_bot",
                "Updates an existing Telegram bot account (partial update).",
                McpArgs.schema(props, List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    TelegramBotAccount existing = botService.getById(McpArgs.requiredLong(args, "id"));
                    if (args.has("name")) existing.setName(McpArgs.optionalString(args, "name"));
                    String token = McpArgs.optionalString(args, "botToken");
                    if (token != null && !token.isBlank()) existing.setBotToken(token.trim());
                    String secret = McpArgs.optionalString(args, "webhookSecret");
                    if (secret != null && !secret.isBlank()) existing.setWebhookSecret(secret.trim());
                    if (args.has("webhookUrl")) existing.setWebhookUrl(McpArgs.optionalString(args, "webhookUrl"));
                    Boolean autoReg = McpArgs.optionalBoolean(args, "webhookAutoRegister");
                    if (autoReg != null) existing.setWebhookAutoRegister(autoReg);
                    Boolean reqSub = McpArgs.optionalBoolean(args, "requireActiveSubscriber");
                    if (reqSub != null) existing.setRequireActiveSubscriber(reqSub);
                    if (args.has("welcomeMessage")) existing.setWelcomeMessage(McpArgs.optionalString(args, "welcomeMessage"));
                    if (args.has("goodbyeMessage")) existing.setGoodbyeMessage(McpArgs.optionalString(args, "goodbyeMessage"));
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    if (active != null) existing.setActive(active);
                    Boolean isDefault = McpArgs.optionalBoolean(args, "isDefault");
                    if (isDefault != null) existing.setDefault(isDefault);
                    Long ownerId = existing.getCompany() == null ? null : existing.getCompany().getId();
                    return TelegramBotAccountResponseDto.from(botService.save(existing, ownerId));
                }
        );
    }

    @Bean
    McpTool listTelegramSubscribersTool(TelegramSubscriberService subscriberService) {
        return new McpToolDefinition(
                "list_telegram_subscribers",
                "Lists Telegram subscribers (active only by default).",
                McpArgs.schema(Map.of(
                        "activeOnly", McpArgs.prop("boolean", "If true (default), lists only active subscribers.")
                ), List.of()),
                McpScope.READ,
                (args, principal) -> {
                    boolean activeOnly = McpArgs.optionalBoolean(args, "activeOnly", true);
                    return (activeOnly ? subscriberService.listActive() : subscriberService.listAll())
                            .stream()
                            .map(TelegramSubscriberResponseDto::from)
                            .toList();
                }
        );
    }

    // --- WhatsApp Devices ---

    @Bean
    McpTool listWhatsAppDevicesTool(WhatsAppDeviceService deviceService) {
        return new McpToolDefinition(
                "list_whatsapp_devices",
                "Lists WhatsApp GOWA devices accessible to this MCP key (passwords are never returned).",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                (args, principal) -> deviceService.listAll().stream()
                        .map(WhatsAppDeviceResponseDto::from)
                        .toList()
        );
    }

    @Bean
    McpTool getWhatsAppDeviceStatusTool(WhatsAppDeviceService deviceService) {
        return new McpToolDefinition(
                "get_whatsapp_device_status",
                "Fetches live connection status of a WhatsApp GOWA device by ID.",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "WhatsApp device ID.")), List.of("id")),
                McpScope.READ,
                (args, principal) -> deviceService.status(McpArgs.requiredLong(args, "id"))
        );
    }

    @Bean
    McpTool createWhatsAppDeviceTool(WhatsAppDeviceService deviceService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("clientCode", McpArgs.prop("string", "Unique client code for the device."));
        props.put("companyId", McpArgs.prop("integer", "Owner company ID (global keys only)."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("deviceId", McpArgs.prop("string", "Optional existing GOWA device ID to adopt."));
        props.put("apiUrl", McpArgs.prop("string", "Optional custom GOWA instance base URL."));
        props.put("basicAuthUser", McpArgs.prop("string", "Optional GOWA Basic Auth username."));
        props.put("basicAuthPassword", McpArgs.prop("string", "Optional GOWA Basic Auth password (encrypted at rest)."));
        props.put("active", McpArgs.prop("boolean", "Active flag (default true)."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only; default false)."));

        return new McpToolDefinition(
                "create_whatsapp_device",
                "Creates (or adopts) a WhatsApp GOWA device.",
                McpArgs.schema(props, List.of("clientCode")),
                McpScope.WRITE,
                (args, principal) -> {
                    WhatsAppDevice device = new WhatsAppDevice();
                    device.setClientCode(McpArgs.requiredString(args, "clientCode").trim());
                    device.setName(McpArgs.optionalString(args, "name"));
                    device.setDeviceId(McpArgs.optionalString(args, "deviceId"));
                    device.setApiUrl(McpArgs.optionalString(args, "apiUrl"));
                    device.setBasicAuthUser(McpArgs.optionalString(args, "basicAuthUser"));
                    device.setBasicAuthPassword(McpArgs.optionalString(args, "basicAuthPassword"));
                    device.setActive(McpArgs.optionalBoolean(args, "active", true));
                    device.setDefault(McpArgs.optionalBoolean(args, "isDefault", false));
                    return WhatsAppDeviceResponseDto.from(
                            deviceService.save(device, McpArgs.optionalLong(args, "companyId")));
                }
        );
    }

    @Bean
    McpTool updateWhatsAppDeviceTool(WhatsAppDeviceService deviceService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "WhatsApp device ID to update."));
        props.put("name", McpArgs.prop("string", "Display name."));
        props.put("apiUrl", McpArgs.prop("string", "Custom GOWA base URL."));
        props.put("basicAuthUser", McpArgs.prop("string", "GOWA Basic Auth username."));
        props.put("basicAuthPassword", McpArgs.prop("string", "New GOWA Basic Auth password (omit to keep current)."));
        props.put("active", McpArgs.prop("boolean", "Active flag."));
        props.put("isDefault", McpArgs.prop("boolean", "Global default flag (global keys only)."));

        return new McpToolDefinition(
                "update_whatsapp_device",
                "Updates an existing WhatsApp GOWA device (partial update).",
                McpArgs.schema(props, List.of("id")),
                McpScope.WRITE,
                (args, principal) -> {
                    WhatsAppDevice existing = deviceService.getById(McpArgs.requiredLong(args, "id"));
                    if (args.has("name")) existing.setName(McpArgs.optionalString(args, "name"));
                    if (args.has("apiUrl")) existing.setApiUrl(McpArgs.optionalString(args, "apiUrl"));
                    if (args.has("basicAuthUser")) existing.setBasicAuthUser(McpArgs.optionalString(args, "basicAuthUser"));
                    String pwd = McpArgs.optionalString(args, "basicAuthPassword");
                    if (pwd != null && !pwd.isBlank()) existing.setBasicAuthPassword(pwd);
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    if (active != null) existing.setActive(active);
                    Boolean isDefault = McpArgs.optionalBoolean(args, "isDefault");
                    if (isDefault != null) existing.setDefault(isDefault);
                    Long ownerId = existing.getCompany() == null ? null : existing.getCompany().getId();
                    return WhatsAppDeviceResponseDto.from(deviceService.save(existing, ownerId));
                }
        );
    }

    @Bean
    McpTool reconnectWhatsAppDeviceTool(WhatsAppDeviceService deviceService) {
        return new McpToolDefinition(
                "reconnect_whatsapp_device",
                "Triggers a GOWA session reconnect for a provisioned WhatsApp device.",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "WhatsApp device ID.")), List.of("id")),
                McpScope.WRITE,
                (args, principal) -> deviceService.reconnect(McpArgs.requiredLong(args, "id"))
        );
    }

    // --- Companies (Global MCP keys only) ---

    @Bean
    McpTool listCompaniesTool(CompanyService companyService) {
        return new McpToolDefinition(
                "list_companies",
                "Lists all companies (requires a global MCP key with READ scope).",
                McpArgs.schema(Map.of(), List.of()),
                McpScope.READ,
                true,
                (args, principal) -> companyService.listAll().stream()
                        .map(CompanyResponseDto::from)
                        .toList()
        );
    }

    @Bean
    McpTool getCompanyTool(CompanyService companyService) {
        return new McpToolDefinition(
                "get_company",
                "Gets a company by ID (requires a global MCP key with READ scope).",
                McpArgs.schema(Map.of("id", McpArgs.prop("integer", "Company ID.")), List.of("id")),
                McpScope.READ,
                true,
                (args, principal) -> CompanyResponseDto.from(
                        companyService.getById(McpArgs.requiredLong(args, "id")))
        );
    }

    @Bean
    McpTool createCompanyTool(CompanyService companyService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("code", McpArgs.prop("string", "Unique lowercase company code (e.g. acme)."));
        props.put("name", McpArgs.prop("string", "Company display name."));
        props.put("taxId", McpArgs.prop("string", "Optional tax ID."));
        props.put("contactEmail", McpArgs.prop("string", "Optional contact email."));
        props.put("contactPhone", McpArgs.prop("string", "Optional contact phone."));
        props.put("notes", McpArgs.prop("string", "Optional notes."));
        props.put("active", McpArgs.prop("boolean", "Active flag (default true)."));

        return new McpToolDefinition(
                "create_company",
                "Creates a new company (requires a global MCP key with ADMIN scope).",
                McpArgs.schema(props, List.of("code", "name")),
                McpScope.ADMIN,
                true,
                (args, principal) -> {
                    Company company = new Company();
                    company.setCode(McpArgs.requiredString(args, "code").trim());
                    company.setName(McpArgs.requiredString(args, "name").trim());
                    company.setTaxId(McpArgs.optionalString(args, "taxId"));
                    company.setContactEmail(McpArgs.optionalString(args, "contactEmail"));
                    company.setContactPhone(McpArgs.optionalString(args, "contactPhone"));
                    company.setNotes(McpArgs.optionalString(args, "notes"));
                    company.setActive(McpArgs.optionalBoolean(args, "active", true));
                    return CompanyResponseDto.from(companyService.save(company));
                }
        );
    }

    @Bean
    McpTool updateCompanyTool(CompanyService companyService) {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("id", McpArgs.prop("integer", "Company ID to update."));
        props.put("code", McpArgs.prop("string", "New company code."));
        props.put("name", McpArgs.prop("string", "New company display name."));
        props.put("taxId", McpArgs.prop("string", "Tax ID."));
        props.put("contactEmail", McpArgs.prop("string", "Contact email."));
        props.put("contactPhone", McpArgs.prop("string", "Contact phone."));
        props.put("notes", McpArgs.prop("string", "Notes."));
        props.put("active", McpArgs.prop("boolean", "Active flag."));

        return new McpToolDefinition(
                "update_company",
                "Updates an existing company (requires a global MCP key with ADMIN scope).",
                McpArgs.schema(props, List.of("id")),
                McpScope.ADMIN,
                true,
                (args, principal) -> {
                    Company existing = companyService.getById(McpArgs.requiredLong(args, "id"));
                    String code = McpArgs.optionalString(args, "code");
                    if (code != null && !code.isBlank()) existing.setCode(code.trim());
                    String name = McpArgs.optionalString(args, "name");
                    if (name != null && !name.isBlank()) existing.setName(name.trim());
                    if (args.has("taxId")) existing.setTaxId(McpArgs.optionalString(args, "taxId"));
                    if (args.has("contactEmail")) existing.setContactEmail(McpArgs.optionalString(args, "contactEmail"));
                    if (args.has("contactPhone")) existing.setContactPhone(McpArgs.optionalString(args, "contactPhone"));
                    if (args.has("notes")) existing.setNotes(McpArgs.optionalString(args, "notes"));
                    Boolean active = McpArgs.optionalBoolean(args, "active");
                    if (active != null) existing.setActive(active);
                    return CompanyResponseDto.from(companyService.save(existing));
                }
        );
    }
}
