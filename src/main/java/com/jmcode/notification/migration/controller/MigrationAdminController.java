package com.jmcode.notification.migration.controller;

import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationScope;
import com.jmcode.notification.migration.dto.SyncPushReport;
import com.jmcode.notification.migration.dto.SyncStatusDto;
import com.jmcode.notification.migration.service.MigrationService;
import com.jmcode.notification.migration.service.SyncPushService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Set;

/**
 * Exportación e importación de configuración en JSON para migrar datos entre entornos
 * (por ejemplo, de stage a producción).
 *
 * <p>Accesible por {@code SUPER_ADMIN} (todas las secciones y filtro opcional por empresa)
 * y por {@code ADMIN} (acotado a su empresa; no puede exportar ni importar {@code COMPANIES}).
 */
@RestController
@RequestMapping("/api/v1/admin/migration")
@Tag(name = "Migration", description = "Exportación e importación selectiva de configuración (stage → prod)")
@SecurityRequirement(name = "adminJwt")
@RequiredArgsConstructor
public class MigrationAdminController {

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);

    private final MigrationService migrationService;
    private final SyncPushService syncPushService;

    @GetMapping(value = "/export", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Exportar configuración a JSON",
            description = "Exporta las secciones seleccionadas (`COMPANIES`, `EMAIL_ACCOUNTS`, `EMAIL_TEMPLATES`, "
                    + "`TELEGRAM_BOTS`). Si no se indica `include`, exporta todo lo permitido para el rol. "
                    + "Con `includeSecrets=true` descifra passwords SMTP e incluye tokens de Telegram para poder "
                    + "importarlos en otro entorno con distinta clave de cifrado.")
    public ResponseEntity<MigrationExportBundle> exportConfig(
            @Parameter(description = "Secciones a exportar; omitido = todas las permitidas para el rol")
            @RequestParam(required = false) Set<MigrationScope> include,
            @Parameter(description = "Filtrar por ID de empresa (sólo SUPER_ADMIN)")
            @RequestParam(required = false) Long companyId,
            @Parameter(description = "Incluir passwords SMTP descifrados y tokens/secrets de Telegram (default false)")
            @RequestParam(defaultValue = "false") boolean includeSecrets,
            @Parameter(description = "Si es true, añade Content-Disposition para descargar como archivo .json")
            @RequestParam(defaultValue = "false") boolean download
    ) {
        MigrationExportBundle bundle = migrationService.exportData(include, companyId, includeSecrets);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON);
        if (download) {
            String filename = "jm-notification-export-" + FILE_TS.format(bundle.exportedAt()) + ".json";
            response.header(HttpHeaders.CONTENT_DISPOSITION,
                    ContentDisposition.attachment().filename(filename).build().toString());
        }
        return response.body(bundle);
    }

    @PostMapping(value = "/import", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Importar configuración desde JSON",
            description = "Importa el JSON producido por `/export`. Permite elegir secciones con `include` "
                    + "(omitido = todas las presentes en el JSON), estrategia de conflicto (`UPSERT`, `SKIP`, `FAIL`) "
                    + "y simulación sin persistir (`dryRun=true`).")
    public MigrationImportReport importConfig(
            @Valid @RequestBody MigrationExportBundle bundle,
            @Parameter(description = "Secciones a importar del JSON; omitido = todas las presentes")
            @RequestParam(required = false) Set<MigrationScope> include,
            @Parameter(description = "Qué hacer si el registro ya existe: UPSERT (default), SKIP o FAIL")
            @RequestParam(defaultValue = "UPSERT") ConflictStrategy conflictStrategy,
            @Parameter(description = "Si es true, valida y calcula el reporte pero revierte la transacción")
            @RequestParam(defaultValue = "false") boolean dryRun
    ) {
        return migrationService.importData(bundle, include, conflictStrategy, dryRun);
    }

    @GetMapping(value = "/sync-status", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Consultar estado de sincronización saliente",
            description = "Indica si el push hacia otro entorno está habilitado y configurado (sin exponer tokens).")
    public SyncStatusDto syncStatus() {
        return syncPushService.getStatus();
    }

    @PostMapping(value = "/push", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Sincronizar lote de configuración al entorno destino (Stage → Prod)",
            description = "Exporta las secciones seleccionadas (por defecto `EMAIL_TEMPLATES`) respetando "
                    + "el ámbito de empresa del usuario y las empuja al entorno configurado en `SYNC_TARGET_URL`.")
    public SyncPushReport pushToTarget(
            @Parameter(description = "Secciones a sincronizar; omitido = EMAIL_TEMPLATES")
            @RequestParam(required = false) Set<MigrationScope> include,
            @Parameter(description = "Filtrar por ID de empresa (sólo SUPER_ADMIN)")
            @RequestParam(required = false) Long companyId,
            @Parameter(description = "Incluir passwords SMTP descifrados y tokens de Telegram (default false)")
            @RequestParam(defaultValue = "false") boolean includeSecrets,
            @Parameter(description = "Estrategia ante conflicto en destino: UPSERT (default), SKIP o FAIL")
            @RequestParam(defaultValue = "UPSERT") ConflictStrategy conflictStrategy,
            @Parameter(description = "Si es true, valida y simula en destino sin persistir ni actualizar lastSyncedAt")
            @RequestParam(defaultValue = "false") boolean dryRun
    ) {
        return syncPushService.pushMigration(include, companyId, includeSecrets, conflictStrategy, dryRun);
    }
}
