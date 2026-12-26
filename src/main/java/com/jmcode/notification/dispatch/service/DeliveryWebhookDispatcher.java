package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.dispatch.config.WebhookProperties;
import com.jmcode.notification.dispatch.dto.DeliveryWebhookPayload;
import com.jmcode.notification.dispatch.entity.NotificationLog;
import com.jmcode.notification.email.service.PasswordEncryptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;

/**
 * Emite callbacks HTTP POST firmados con HMAC-SHA256 cuando una notificación encolada
 * alcanza un estado terminal. Reintenta errores de red/5xx/429 de forma acotada y nunca
 * propaga excepciones para no afectar el estado persistido de la notificación.
 */
@Service
public class DeliveryWebhookDispatcher {

    private static final Logger log = LoggerFactory.getLogger(DeliveryWebhookDispatcher.class);

    private final WebhookProperties properties;
    private final WebhookUrlValidator urlValidator;
    private final PasswordEncryptor passwordEncryptor;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public DeliveryWebhookDispatcher(
            WebhookProperties properties,
            WebhookUrlValidator urlValidator,
            PasswordEncryptor passwordEncryptor,
            ObjectMapper objectMapper
    ) {
        this.properties = properties;
        this.urlValidator = urlValidator;
        this.passwordEncryptor = passwordEncryptor;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout((int) Math.max(500L, properties.connectTimeout().toMillis()));
        factory.setReadTimeout((int) Math.max(500L, properties.readTimeout().toMillis()));
        this.restClient = RestClient.builder().requestFactory(factory).build();
    }

    public boolean dispatch(NotificationLog entry) {
        if (!properties.enabled() || entry == null || !StringUtils.hasText(entry.getCallbackUrl())) {
            return false;
        }

        URI target;
        try {
            // Re-valida antes de cada envío para mitigar DNS rebinding.
            target = urlValidator.validate(entry.getCallbackUrl());
        } catch (IllegalArgumentException ex) {
            log.warn("Skipping delivery webhook for notification id={}: {}", entry.getId(), ex.getMessage());
            return false;
        }

        DeliveryWebhookPayload payload = DeliveryWebhookPayload.from(entry);
        String rawBody = objectMapper.writeValueAsString(payload);
        String secret = decryptSecret(entry.getCallbackSecret());

        int maxAttempts = Math.max(1, properties.maxAttempts());
        long retryDelayMs = Math.max(0L, properties.retryDelay().toMillis());

        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            long epochSeconds = Instant.now().getEpochSecond();
            try {
                RestClient.RequestBodySpec spec = restClient.post()
                        .uri(target)
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(WebhookSigner.EVENT_HEADER, DeliveryWebhookPayload.EVENT_COMPLETED)
                        .header(WebhookSigner.NOTIFICATION_ID_HEADER, String.valueOf(entry.getId()))
                        .header(WebhookSigner.TIMESTAMP_HEADER, String.valueOf(epochSeconds));
                if (StringUtils.hasText(secret)) {
                    spec = spec.header(WebhookSigner.SIGNATURE_HEADER, WebhookSigner.sign(secret, epochSeconds, rawBody));
                }
                spec.body(rawBody).retrieve().toBodilessEntity();
                log.info("Delivery webhook sent for notification id={} status={} attempt={}/{}",
                        entry.getId(), entry.getStatus(), attempt, maxAttempts);
                return true;
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                boolean retryable = status == 429 || status >= 500;
                log.warn("Delivery webhook for notification id={} returned HTTP {} (attempt {}/{}, retryable={})",
                        entry.getId(), status, attempt, maxAttempts, retryable);
                if (!retryable || attempt == maxAttempts) {
                    return false;
                }
            } catch (Exception ex) {
                log.warn("Delivery webhook for notification id={} failed (attempt {}/{}): {}",
                        entry.getId(), attempt, maxAttempts, ex.getMessage());
                if (attempt == maxAttempts) {
                    return false;
                }
            }
            sleepBeforeRetry(retryDelayMs * attempt);
        }
        return false;
    }

    private String decryptSecret(String storedSecret) {
        if (!StringUtils.hasText(storedSecret)) {
            return null;
        }
        try {
            return passwordEncryptor.decrypt(storedSecret);
        } catch (RuntimeException ex) {
            log.warn("Could not decrypt webhook secret; sending callback without signature", ex);
            return null;
        }
    }

    private static void sleepBeforeRetry(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
