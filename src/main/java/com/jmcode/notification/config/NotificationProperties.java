package com.jmcode.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "notification")
public record NotificationProperties(
        @DefaultValue Email email,
        @DefaultValue WhatsApp whatsapp,
        @DefaultValue Telegram telegram,
        @DefaultValue Queue queue,
        @DefaultValue Sync sync,
        @DefaultValue Mcp mcp
) {

    public record Email(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("") String from,
            /** Clave AES en Base64 (16/24/32 bytes) para cifrar passwords SMTP en BD. */
            @DefaultValue("") String passwordEncryptionKey
    ) {
    }

    /**
     * Instancia GOWA (go-whatsapp-web-multidevice) por defecto. Cada fila
     * {@code whatsapp_devices} puede traer su propia URL y sus credenciales; cuando no lo
     * hace, usa estas.
     */
    public record WhatsApp(
            @DefaultValue("false") boolean enabled,
            /** Base URL de la instancia GOWA, sin path. */
            @DefaultValue("") String apiUrl,
            /** Usuario de Basic Auth ({@code APP_BASIC_AUTH}); vacío si la instancia no la exige. */
            @DefaultValue("") String basicAuthUser,
            @DefaultValue("") String basicAuthPassword
    ) {
    }

    public record Telegram(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("https://api.telegram.org") String apiUrl,
            @DefaultValue("") String webhookSecret,
            @DefaultValue("true") boolean requireActiveSubscriber,
            @DefaultValue("") String welcomeMessage,
            @DefaultValue("") String goodbyeMessage,
            @DefaultValue("") String webhookUrl,
            @DefaultValue("false") boolean webhookAutoRegister,
            /**
             * Timeout de lectura para {@code sendDocument}. Subir un adjunto tarda mucho más
             * que enviar texto, así que no puede compartir el read-timeout general de
             * {@code spring.http.clients} (con 15s fallaba con "Request cancelled").
             */
            @DefaultValue("2m") Duration uploadReadTimeout,
            @DefaultValue("10s") Duration uploadConnectTimeout
    ) {
    }

    /**
     * Cola persistente en BD para envíos asíncronos y reintentos con backoff exponencial.
     */
    public record Queue(
            @DefaultValue("true") boolean workerEnabled,
            @DefaultValue("5s") Duration pollInterval,
            @DefaultValue("20") int batchSize,
            @DefaultValue("4") int deliveryConcurrency,
            @DefaultValue("3") int maxAttempts,
            @DefaultValue("30s") Duration initialBackoff,
            @DefaultValue("15m") Duration maxBackoff,
            @DefaultValue("5m") Duration processingTimeout
    ) {
    }

    /**
     * Sincronización entre entornos (Stage → Producción).
     * {@code enabled}, {@code targetUrl} y {@code targetToken} aplican en el emisor (Stage);
     * {@code inboundToken} aplica en el receptor (Prod).
     */
    public record Sync(
            @DefaultValue("false") boolean enabled,
            @DefaultValue("") String targetUrl,
            @DefaultValue("") String targetToken,
            @DefaultValue("") String inboundToken
    ) {
        public boolean isOutboundConfigured() {
            return targetUrl != null && !targetUrl.isBlank()
                    && targetToken != null && !targetToken.isBlank();
        }

        public boolean isInboundConfigured() {
            return inboundToken != null && !inboundToken.isBlank();
        }

        public String normalizedTargetUrl() {
            if (targetUrl == null || targetUrl.isBlank()) {
                return "";
            }
            String trimmed = targetUrl.trim();
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.substring(0, trimmed.length() - 1);
            }
            return trimmed;
        }
    }

    /**
     * Servidor MCP (Model Context Protocol) sobre Streamable HTTP en {@code /mcp}.
     */
    public record Mcp(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("120") int requestsPerMinute,
            @DefaultValue("120") int burst
    ) {
    }
}
