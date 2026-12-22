package com.jmcode.notification.mcp.controller;

import com.jmcode.notification.mcp.dto.CreateMcpApiKeyRequestDto;
import com.jmcode.notification.mcp.dto.CreatedMcpApiKeyResponseDto;
import com.jmcode.notification.mcp.dto.McpApiKeyResponseDto;
import com.jmcode.notification.mcp.dto.UpdateMcpApiKeyActiveRequestDto;
import com.jmcode.notification.mcp.service.McpApiKeyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/mcp-keys")
@Tag(name = "MCP API Keys",
        description = "Claves API dedicadas para conexiones MCP (modelos de IA). "
                + "El ADMIN gestiona las de su empresa; el SUPER_ADMIN también puede crear claves globales.")
@SecurityRequirement(name = "adminJwt")
@RequiredArgsConstructor
public class McpApiKeyAdminController {

    private final McpApiKeyService mcpApiKeyService;

    @GetMapping
    @Operation(summary = "Listar claves MCP registradas", description = "Filtra por empresa con ?companyId=")
    public List<McpApiKeyResponseDto> list(@RequestParam(required = false) Long companyId) {
        return mcpApiKeyService.list(companyId).stream().map(McpApiKeyResponseDto::from).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Crear clave MCP; devuelve la apiKey (jmm_...) UNA sola vez",
            description = "El ADMIN la crea siempre en su empresa; el SUPER_ADMIN puede indicar companyId u omitirlo para clave global.")
    public CreatedMcpApiKeyResponseDto create(@Valid @RequestBody CreateMcpApiKeyRequestDto dto) {
        var created = mcpApiKeyService.create(
                dto.name(), dto.description(), dto.companyId(), dto.scopes(), dto.expiresAt());
        return CreatedMcpApiKeyResponseDto.from(created.key(), created.plainKey());
    }

    @PostMapping("/{id}/rotate")
    @Operation(summary = "Rotar clave MCP; devuelve la nueva apiKey UNA sola vez")
    public CreatedMcpApiKeyResponseDto rotate(@PathVariable Long id) {
        var rotated = mcpApiKeyService.rotateKey(id);
        return CreatedMcpApiKeyResponseDto.from(rotated.key(), rotated.plainKey());
    }

    @PatchMapping("/{id}/active")
    @Operation(summary = "Activar o desactivar una clave MCP")
    public McpApiKeyResponseDto setActive(
            @PathVariable Long id,
            @Valid @RequestBody UpdateMcpApiKeyActiveRequestDto dto
    ) {
        return McpApiKeyResponseDto.from(mcpApiKeyService.setActive(id, dto.active()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Revocar y eliminar una clave MCP")
    public void delete(@PathVariable Long id) {
        mcpApiKeyService.delete(id);
    }
}
