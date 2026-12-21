package com.jmcode.notification.email.controller;

import com.jmcode.notification.email.entity.EmailTemplate;
import com.jmcode.notification.email.service.EmailTemplateService;
import com.jmcode.notification.email.dto.EmailTemplateRequestDto;
import com.jmcode.notification.email.dto.EmailTemplateResponseDto;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.SyncPushReport;
import com.jmcode.notification.migration.service.SyncPushService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Plantillas de correo por empresa. Antes sólo existían en base de datos, sin ningún
 * endpoint para cargarlas: el administrador de la empresa las gestiona desde aquí.
 */
@RestController
@RequestMapping("/api/v1/admin/email-templates")
@Tag(name = "Email Templates",
        description = "Plantillas de correo por empresa. El ADMIN de una empresa sólo ve y edita las suyas")
@SecurityRequirement(name = "adminJwt")
@RequiredArgsConstructor
public class EmailTemplateAdminController {

    private final EmailTemplateService templateService;
    private final SyncPushService syncPushService;

    @GetMapping
    @Operation(summary = "Listar plantillas")
    public List<EmailTemplateResponseDto> list() {
        return templateService.listAll().stream().map(EmailTemplateResponseDto::from).toList();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Obtener plantilla por ID")
    public EmailTemplateResponseDto getById(@PathVariable Long id) {
        return EmailTemplateResponseDto.from(templateService.getById(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crear plantilla", description = "Los placeholders tienen la forma {{variable}}.")
    public EmailTemplateResponseDto create(@Valid @RequestBody EmailTemplateRequestDto dto) {
        return EmailTemplateResponseDto.from(
                templateService.save(dto.applyTo(new EmailTemplate()), dto.companyId()));
    }

    @PutMapping("/{id}")
    @Operation(summary = "Actualizar plantilla")
    public EmailTemplateResponseDto update(@PathVariable Long id, @Valid @RequestBody EmailTemplateRequestDto dto) {
        return EmailTemplateResponseDto.from(
                templateService.save(dto.applyTo(templateService.getById(id)), dto.companyId()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Eliminar plantilla")
    public void delete(@PathVariable Long id) {
        templateService.delete(id);
    }

    @PostMapping("/{id}/sync")
    @Operation(
            summary = "Sincronizar plantilla al entorno destino (Stage → Prod)",
            description = "Empuja la plantilla al entorno configurado en `SYNC_TARGET_URL`. "
                    + "Con `dryRun=true` simula en destino sin persistir ni actualizar `lastSyncedAt`.")
    public SyncPushReport syncToTarget(
            @PathVariable Long id,
            @Parameter(description = "Estrategia ante conflicto en destino: UPSERT (default), SKIP o FAIL")
            @RequestParam(defaultValue = "UPSERT") ConflictStrategy conflictStrategy,
            @Parameter(description = "Si es true, valida y simula en destino sin aplicar cambios")
            @RequestParam(defaultValue = "false") boolean dryRun
    ) {
        return syncPushService.pushEmailTemplate(id, conflictStrategy, dryRun);
    }
}
