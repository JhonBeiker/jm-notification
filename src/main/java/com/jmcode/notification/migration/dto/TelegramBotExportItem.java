package com.jmcode.notification.migration.dto;

import com.jmcode.notification.telegram.entity.TelegramBotAccount;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TelegramBotExportItem(
        @Size(max = 64) String companyCode,
        @NotBlank @Size(max = 64) String clientCode,
        @Size(max = 128) String name,
        @Size(max = 255) String botToken,
        @Size(max = 255) String apiUrl,
        @Size(max = 255) String webhookSecret,
        @Size(max = 512) String webhookUrl,
        Boolean webhookAutoRegister,
        Boolean requireActiveSubscriber,
        @Size(max = 512) String welcomeMessage,
        @Size(max = 512) String goodbyeMessage,
        Boolean active,
        Boolean isDefault
) {

    private static final String DEFAULT_API_URL = "https://api.telegram.org";

    public static TelegramBotExportItem from(TelegramBotAccount account, boolean includeSecrets) {
        return new TelegramBotExportItem(
                account.getCompany() == null ? null : account.getCompany().getCode(),
                account.getClientCode(),
                account.getName(),
                includeSecrets ? account.getBotToken() : null,
                account.getApiUrl(),
                includeSecrets ? account.getWebhookSecret() : null,
                account.getWebhookUrl(),
                account.isWebhookAutoRegister(),
                account.isRequireActiveSubscriber(),
                account.getWelcomeMessage(),
                account.getGoodbyeMessage(),
                account.isActive(),
                account.isDefault()
        );
    }

    /**
     * Aplica todos los campos excepto {@code company}, {@code botToken} y {@code webhookSecret},
     * que resuelve el servicio según {@code includesSecrets} y si la cuenta ya existía.
     */
    public TelegramBotAccount applyTo(TelegramBotAccount entity) {
        entity.setClientCode(clientCode.trim());
        entity.setName(trimToNull(name));
        entity.setApiUrl(apiUrl == null || apiUrl.isBlank() ? DEFAULT_API_URL : apiUrl.trim());
        entity.setWebhookUrl(trimToNull(webhookUrl));
        entity.setWebhookAutoRegister(Boolean.TRUE.equals(webhookAutoRegister));
        entity.setRequireActiveSubscriber(requireActiveSubscriber == null || requireActiveSubscriber);
        if (welcomeMessage != null) {
            entity.setWelcomeMessage(welcomeMessage);
        }
        if (goodbyeMessage != null) {
            entity.setGoodbyeMessage(goodbyeMessage);
        }
        entity.setActive(active == null || active);
        entity.setDefault(Boolean.TRUE.equals(isDefault));
        return entity;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
