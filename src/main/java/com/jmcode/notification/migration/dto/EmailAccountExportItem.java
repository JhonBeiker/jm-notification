package com.jmcode.notification.migration.dto;

import com.jmcode.notification.email.entity.EmailAccount;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record EmailAccountExportItem(
        @Size(max = 64) String companyCode,
        @NotBlank @Size(max = 64) String clientCode,
        @Size(max = 128) String name,
        @NotBlank @Size(max = 255) String host,
        @Min(1) @Max(65535) Integer port,
        @NotBlank @Size(max = 255) String username,
        @Size(max = 255) String password,
        @Size(max = 255) String fromAddress,
        @Size(max = 128) String fromName,
        @Size(max = 255) String replyTo,
        @Size(max = 16) String protocol,
        Boolean auth,
        Boolean starttlsEnable,
        Boolean starttlsRequired,
        Boolean sslEnable,
        Boolean active,
        Boolean isDefault,
        @Min(100) Integer connectionTimeoutMs,
        @Min(100) Integer timeoutMs,
        @Min(100) Integer writeTimeoutMs
) {

    public static EmailAccountExportItem from(EmailAccount account, String decryptedPassword) {
        return new EmailAccountExportItem(
                account.getCompany() == null ? null : account.getCompany().getCode(),
                account.getClientCode(),
                account.getName(),
                account.getHost(),
                account.getPort(),
                account.getUsername(),
                decryptedPassword,
                account.getFromAddress(),
                account.getFromName(),
                account.getReplyTo(),
                account.getProtocol(),
                account.isAuth(),
                account.isStarttlsEnable(),
                account.isStarttlsRequired(),
                account.isSslEnable(),
                account.isActive(),
                account.isDefault(),
                account.getConnectionTimeoutMs(),
                account.getTimeoutMs(),
                account.getWriteTimeoutMs()
        );
    }

    /**
     * Aplica todos los campos excepto {@code company} y {@code password}, que resuelve
     * el servicio de migración (por cifrado y ámbito de empresa).
     */
    public EmailAccount applyTo(EmailAccount entity) {
        entity.setClientCode(clientCode.trim());
        entity.setName(trimToNull(name));
        entity.setHost(host.trim());
        entity.setPort(port == null ? 587 : port);
        entity.setUsername(username.trim());
        entity.setFromAddress(trimToNull(fromAddress));
        entity.setFromName(trimToNull(fromName));
        entity.setReplyTo(trimToNull(replyTo));
        entity.setProtocol(protocol == null || protocol.isBlank() ? "smtp" : protocol.trim().toLowerCase());
        entity.setAuth(auth == null || auth);
        entity.setStarttlsEnable(starttlsEnable == null || starttlsEnable);
        entity.setStarttlsRequired(Boolean.TRUE.equals(starttlsRequired));
        entity.setSslEnable(Boolean.TRUE.equals(sslEnable));
        entity.setActive(active == null || active);
        entity.setDefault(Boolean.TRUE.equals(isDefault));
        entity.setConnectionTimeoutMs(connectionTimeoutMs == null ? 10000 : connectionTimeoutMs);
        entity.setTimeoutMs(timeoutMs == null ? 10000 : timeoutMs);
        entity.setWriteTimeoutMs(writeTimeoutMs == null ? 10000 : writeTimeoutMs);
        return entity;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
