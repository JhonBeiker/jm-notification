package com.jmcode.notification.security.dto;

import com.jmcode.notification.security.entity.ApiClient;

import java.time.Instant;

public record ApiClientResponseDto(
        Long id,
        Long companyId,
        String companyCode,
        String name,
        String contactEmail,
        String apiKeyPrefix,
        boolean active,
        String webhookUrl,
        boolean hasWebhookSecret,
        Instant lastUsedAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static ApiClientResponseDto from(ApiClient client) {
        return new ApiClientResponseDto(
                client.getId(),
                client.getCompany() == null ? null : client.getCompany().getId(),
                client.getCompany() == null ? null : client.getCompany().getCode(),
                client.getName(),
                client.getContactEmail(),
                client.getApiKeyPrefix(),
                client.isActive(),
                client.getWebhookUrl(),
                client.getWebhookSecret() != null && !client.getWebhookSecret().isBlank(),
                client.getLastUsedAt(),
                client.getCreatedAt(),
                client.getUpdatedAt());
    }
}
