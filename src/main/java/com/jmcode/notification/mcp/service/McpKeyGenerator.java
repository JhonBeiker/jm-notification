package com.jmcode.notification.mcp.service;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;

@Component
public class McpKeyGenerator {

    public static final String PREFIX = "jmm_";
    private static final int RANDOM_BYTES = 32;

    private final SecureRandom random = new SecureRandom();

    public GeneratedMcpKey generate() {
        byte[] raw = new byte[RANDOM_BYTES];
        random.nextBytes(raw);
        String token = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        return new GeneratedMcpKey(token, token.substring(0, 12), sha256(token));
    }

    public String hash(String token) {
        return sha256(token);
    }

    private static String sha256(String value) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    public record GeneratedMcpKey(String plainKey, String prefix, String hash) {
    }
}
