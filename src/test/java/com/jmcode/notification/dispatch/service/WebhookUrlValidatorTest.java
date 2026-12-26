package com.jmcode.notification.dispatch.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebhookUrlValidatorTest {

    private final WebhookUrlValidator validator = new WebhookUrlValidator(false);

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "   ",
            "ftp://example.com/hook",
            "file:///etc/passwd",
            "https://user:pass@example.com/hook",
            "http://localhost/hook",
            "http://127.0.0.1:8080/hook",
            "http://10.0.0.1/hook",
            "http://172.16.0.1/hook",
            "http://192.168.1.10/hook",
            "http://169.254.169.254/latest/meta-data/",
            "http://0.0.0.0/hook",
            "http://[::1]/hook",
            "http://[fc00::1]/hook",
            "https://service.internal/hook"
    })
    void rejectsRestrictedOrInvalidUrls(String url) {
        assertThrows(IllegalArgumentException.class, () -> validator.validate(url));
    }

    @Test
    void classifiesPrivateAndPublicAddressesAccurately() throws Exception {
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("127.0.0.1")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("10.1.2.3")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("172.16.5.4")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("192.168.0.1")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("169.254.169.254")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("100.64.0.1")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("::1")));
        assertTrue(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("fc00::1")));
        assertFalse(WebhookUrlValidator.isForbiddenAddress(InetAddress.getByName("93.184.216.34")));
    }

    @Test
    void computesDeterministicHmacSha256Signature() {
        String sig1 = WebhookSigner.sign("top-secret", 1700000000L, "{\"id\":1}");
        String sig2 = WebhookSigner.sign("top-secret", 1700000000L, "{\"id\":1}");
        assertTrue(sig1.startsWith("sha256="));
        assertTrue(sig1.length() == "sha256=".length() + 64);
        assertTrue(sig1.equals(sig2));
    }
}
