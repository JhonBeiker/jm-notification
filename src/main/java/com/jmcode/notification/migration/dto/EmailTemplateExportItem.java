package com.jmcode.notification.migration.dto;

import com.jmcode.notification.email.entity.EmailTemplate;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record EmailTemplateExportItem(
        @Size(max = 64) String companyCode,
        @NotBlank @Size(max = 128) String name,
        @NotBlank @Size(max = 255) String subject,
        @NotBlank String content,
        @Pattern(regexp = "(?i)text|html|", message = "contentType must be 'text' or 'html'")
        String contentType,
        @Size(max = 512) String variables,
        Boolean active
) {

    public static EmailTemplateExportItem from(EmailTemplate template) {
        return new EmailTemplateExportItem(
                template.getCompany() == null ? null : template.getCompany().getCode(),
                template.getName(),
                template.getSubject(),
                template.getContent(),
                template.getContentType(),
                template.getVariables(),
                template.isActive()
        );
    }

    public EmailTemplate applyTo(EmailTemplate entity) {
        entity.setName(name.trim());
        entity.setSubject(subject);
        entity.setContent(content);
        entity.setContentType(contentType == null || contentType.isBlank() ? null : contentType.trim().toLowerCase());
        entity.setVariables(variables);
        entity.setActive(active == null || active);
        return entity;
    }
}
