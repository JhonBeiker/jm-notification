package com.jmcode.notification.migration.dto;

import com.jmcode.notification.company.entity.Company;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CompanyExportItem(
        @NotBlank @Size(max = 64) String code,
        @NotBlank @Size(max = 191) String name,
        @Size(max = 64) String taxId,
        @Email @Size(max = 191) String contactEmail,
        @Size(max = 32) String contactPhone,
        @Size(max = 512) String notes,
        Boolean active
) {

    public static CompanyExportItem from(Company company) {
        return new CompanyExportItem(
                company.getCode(),
                company.getName(),
                company.getTaxId(),
                company.getContactEmail(),
                company.getContactPhone(),
                company.getNotes(),
                company.isActive()
        );
    }

    public Company applyTo(Company entity) {
        entity.setCode(code.trim().toLowerCase());
        entity.setName(name.trim());
        entity.setTaxId(trimToNull(taxId));
        entity.setContactEmail(trimToNull(contactEmail));
        entity.setContactPhone(trimToNull(contactPhone));
        entity.setNotes(trimToNull(notes));
        entity.setActive(active == null || active);
        return entity;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
