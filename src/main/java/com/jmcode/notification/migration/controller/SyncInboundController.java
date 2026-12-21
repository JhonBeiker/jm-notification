package com.jmcode.notification.migration.controller;

import com.jmcode.notification.common.exception.InvalidCredentialsException;
import com.jmcode.notification.config.NotificationProperties;
import com.jmcode.notification.migration.dto.ConflictStrategy;
import com.jmcode.notification.migration.dto.MigrationExportBundle;
import com.jmcode.notification.migration.dto.MigrationImportReport;
import com.jmcode.notification.migration.dto.MigrationScope;
import com.jmcode.notification.migration.service.MigrationService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Set;

/**
 * Receptor dedicado para sincronización entre entornos (Stage → Producción).
 *
 * <p>Se autentica mediante el header {@code X-Sync-Token} comparado en tiempo constante
 * contra {@code notification.sync.inbound-token}. Si la propiedad está vacía, el endpoint
 * permanece deshabilitado (503).
 */
@RestController
@RequestMapping("/api/v1/sync")
@Tag(name = "Sync", description = "Recepción de sincronización entre entornos (Stage → Prod)")
@RequiredArgsConstructor
public class SyncInboundController {

    public static final String SYNC_TOKEN_HEADER = "X-Sync-Token";

    private final NotificationProperties properties;
    private final MigrationService migrationService;

    @PostMapping(value = "/import", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "Recibir paquete de sincronización desde otro entorno",
            description = "Autenticado con el header `X-Sync-Token` (`SYNC_INBOUND_TOKEN`). "
                    + "Importa el bundle mediante las mismas reglas de `/api/v1/admin/migration/import`.")
    public MigrationImportReport receiveSync(
            @RequestHeader(value = SYNC_TOKEN_HEADER, required = false) String syncToken,
            @Valid @RequestBody MigrationExportBundle bundle,
            @Parameter(description = "Secciones a importar; omitido = todas las presentes en el bundle")
            @RequestParam(required = false) Set<MigrationScope> include,
            @Parameter(description = "Estrategia ante conflicto: UPSERT (default), SKIP o FAIL")
            @RequestParam(defaultValue = "UPSERT") ConflictStrategy conflictStrategy,
            @Parameter(description = "Si es true, valida y simula sin persistir")
            @RequestParam(defaultValue = "false") boolean dryRun
    ) {
        NotificationProperties.Sync sync = properties.sync();
        if (!sync.isInboundConfigured()) {
            throw new IllegalStateException("Sync inbound endpoint is disabled");
        }
        if (!isValidToken(sync.inboundToken().trim(), syncToken)) {
            throw new InvalidCredentialsException();
        }
        return migrationService.importData(bundle, include, conflictStrategy, dryRun);
    }

    private static boolean isValidToken(String expected, String provided) {
        if (!StringUtils.hasText(provided)) {
            return false;
        }
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = provided.trim().getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }
}
