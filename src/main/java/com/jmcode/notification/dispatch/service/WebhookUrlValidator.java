package com.jmcode.notification.dispatch.service;

import com.jmcode.notification.dispatch.config.WebhookProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Valida URLs de callback/webhook contra ataques SSRF bloqueando esquemas no HTTP(S),
 * credenciales embebidas y direcciones loopback, privadas, link-local, multicast o no resolubles.
 */
@Component
public class WebhookUrlValidator {

    private final boolean allowPrivateAddresses;

    @Autowired
    public WebhookUrlValidator(WebhookProperties properties) {
        this(properties.allowPrivateAddresses());
    }

    public WebhookUrlValidator(boolean allowPrivateAddresses) {
        this.allowPrivateAddresses = allowPrivateAddresses;
    }

    public URI validate(String rawUrl) {
        if (!StringUtils.hasText(rawUrl)) {
            throw new IllegalArgumentException("Webhook URL must not be blank");
        }
        String trimmed = rawUrl.trim();
        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid webhook URL syntax", ex);
        }

        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            throw new IllegalArgumentException("Webhook URL must use http or https scheme");
        }
        if (uri.getUserInfo() != null) {
            throw new IllegalArgumentException("Webhook URL must not contain embedded credentials");
        }
        String host = uri.getHost();
        if (!StringUtils.hasText(host)) {
            throw new IllegalArgumentException("Webhook URL must include a valid host");
        }

        if (allowPrivateAddresses) {
            return uri;
        }

        String lowerHost = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(lowerHost) || lowerHost.endsWith(".localhost") || lowerHost.endsWith(".internal")) {
            throw new IllegalArgumentException("Webhook URL host is not allowed: " + host);
        }

        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException ex) {
            throw new IllegalArgumentException("Webhook URL host could not be resolved: " + host, ex);
        }
        if (addresses.length == 0) {
            throw new IllegalArgumentException("Webhook URL host resolved to no addresses: " + host);
        }
        for (InetAddress addr : addresses) {
            if (isForbiddenAddress(addr)) {
                throw new IllegalArgumentException("Webhook URL resolves to a restricted/private network address");
            }
        }
        return uri;
    }

    static boolean isForbiddenAddress(InetAddress address) {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = address.getAddress();
        if (bytes.length == 4) {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8 (current network)
            if (b0 == 0) {
                return true;
            }
            // 100.64.0.0/10 (CGNAT / shared address space)
            if (b0 == 100 && (b1 >= 64 && b1 <= 127)) {
                return true;
            }
            // 169.254.0.0/16 (link-local / cloud metadata)
            if (b0 == 169 && b1 == 254) {
                return true;
            }
            // 192.0.0.0/24, 198.18.0.0/15 (benchmarking), 240.0.0.0/4 (reserved)
            if (b0 >= 240 || (b0 == 198 && (b1 == 18 || b1 == 19))) {
                return true;
            }
        } else if (address instanceof Inet6Address) {
            int first = bytes[0] & 0xFF;
            // fc00::/7 (Unique Local Address)
            if ((first & 0xFE) == 0xFC) {
                return true;
            }
        }
        return false;
    }
}
