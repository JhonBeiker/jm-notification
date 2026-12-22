package com.jmcode.notification.config;

import com.jmcode.notification.email.repository.EmailAccountRepository;
import com.jmcode.notification.mcp.repository.McpApiKeyRepository;
import com.jmcode.notification.security.repository.ApiClientRepository;
import com.jmcode.notification.telegram.repository.TelegramBotAccountRepository;
import com.jmcode.notification.whatsapp.repository.WhatsAppDeviceRepository;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

/**
 * Informa al arrancar de qué canales quedan realmente operativos.
 *
 * <p>Sustituye a los antiguos seeds que insertaban una cuenta SMTP y un bot de Telegram
 * con valores placeholder: aquella fila quedaba marcada como cuenta por defecto activa,
 * así que el primer envío fallaba con un error de SMTP en lugar de decir que no había
 * ninguna cuenta configurada.
 */
@Component
@RequiredArgsConstructor
public class StartupConfigurationReport implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(StartupConfigurationReport.class);

    private final NotificationProperties properties;
    private final EmailAccountRepository emailAccountRepository;
    private final TelegramBotAccountRepository telegramBotAccountRepository;
    private final WhatsAppDeviceRepository whatsAppDeviceRepository;
    private final ApiClientRepository apiClientRepository;
    private final McpApiKeyRepository mcpApiKeyRepository;

    @Override
    public void run(ApplicationArguments args) {
        if (properties.email().enabled()) {
            long accounts = emailAccountRepository.count();
            if (accounts == 0) {
                log.warn("EMAIL channel enabled but no SMTP account exists. "
                        + "Create one with POST /api/v1/admin/email-accounts");
            } else {
                log.info("EMAIL channel enabled with {} SMTP account(s)", accounts);
            }
        } else {
            log.info("EMAIL channel disabled (notification.email.enabled=false)");
        }

        if (properties.telegram().enabled()) {
            long bots = telegramBotAccountRepository.countByActiveTrue();
            if (bots == 0) {
                log.warn("TELEGRAM channel enabled but no active bot account exists. "
                        + "Create one with POST /api/v1/admin/telegram-bot-accounts");
            } else {
                log.info("TELEGRAM channel enabled with {} active bot account(s)", bots);
            }
        } else {
            log.info("TELEGRAM channel disabled (notification.telegram.enabled=false)");
        }

        long unscopedKeys = apiClientRepository.countByCompanyIsNull();
        if (unscopedKeys > 0) {
            log.warn("{} API key(s) have no company: they can still send through ANY account. "
                    + "Assign a company with PUT /api/v1/admin/api-clients/{{id}}", unscopedKeys);
        }

        if (properties.whatsapp().enabled()) {
            long devices = whatsAppDeviceRepository.countByActiveTrue();
            if (devices == 0) {
                log.warn("WHATSAPP channel enabled but no active GOWA device exists. "
                        + "Create one with POST /api/v1/admin/whatsapp-devices");
            } else {
                log.info("WHATSAPP channel enabled with {} active GOWA device(s), default instance: {}",
                        devices, properties.whatsapp().apiUrl().isBlank()
                                ? "(none: each device must set its own apiUrl)"
                                : properties.whatsapp().apiUrl());
            }
        } else {
            log.info("WHATSAPP channel disabled (notification.whatsapp.enabled=false)");
        }

        NotificationProperties.Sync sync = properties.sync();
        if (sync.enabled()) {
            if (!sync.isOutboundConfigured()) {
                log.warn("SYNC outbound enabled (notification.sync.enabled=true) but targetUrl or targetToken is empty");
            } else {
                log.info("SYNC outbound enabled -> targetUrl={}", sync.normalizedTargetUrl());
            }
        }
        if (sync.isInboundConfigured()) {
            log.info("SYNC inbound endpoint enabled at POST /api/v1/sync/import");
        }

        if (properties.mcp().enabled()) {
            long mcpKeys = mcpApiKeyRepository.countByActiveTrue();
            log.info("MCP server enabled at POST /mcp with {} active MCP API key(s)", mcpKeys);
        } else {
            log.info("MCP server disabled (notification.mcp.enabled=false)");
        }
    }
}
