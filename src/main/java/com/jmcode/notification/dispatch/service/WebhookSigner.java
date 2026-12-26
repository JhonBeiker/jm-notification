package com.jmcode.notification.dispatch.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * Calcula firmas HMAC-SHA256 ({@code sha256=<hex>}) sobre {@code "<timestamp>.<rawBody>"}
 * para autenticar webhooks salientes.
 */
public final class WebhookSigner {

    public static final String SIGNATURE_HEADER = "X-Webhook-Signature";
    public static final String TIMESTAMP_HEADER = "X-Webhook-Timestamp";
    public static final String EVENT_HEADER = "X-Webhook-Event";
    public static final String NOTIFICATION_ID_HEADER = "X-Notification-Id";

    private static final String HMAC_SHA256 = "HmacSHA256";

    private WebhookSigner() {
    }

    public static String sign(String secret, long epochSeconds, String rawBody) {
        try {
            Mac mac = Mac.getInstance(HMAC_SHA256);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_SHA256));
            String signedPayload = epochSeconds + "." + rawBody;
            byte[] digest = mac.doFinal(signedPayload.getBytes(StandardCharsets.UTF_8));
            return "sha256=" + HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256 webhook signature", ex);
        }
    }
}
