package com.jmcode.notification.security.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Size;

/**
 * Configura (o limpia, si se envía vacío) el webhook saliente de un {@code ApiClient}.
 */
public record UpdateApiClientWebhookRequestDto(
        @Size(max = 512)
        @Schema(description = "URL pública HTTPS/HTTP para callbacks de entrega asíncrona (vacío para desactivar)",
                example = "https://api.cliente.com/webhooks/notifications")
        String webhookUrl,

        @Size(max = 256)
        @Schema(description = "Secreto para firmar el callback con HMAC-SHA256 (X-Webhook-Signature). "
                + "Si se omite al actualizar una URL existente, se conserva el secreto actual.")
        String webhookSecret
) {
}
