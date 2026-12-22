package com.jmcode.notification.mcp.model;

/**
 * Permisos granulares asignables a una clave MCP.
 * <ul>
 *     <li>{@link #READ}: consultar plantillas, cuentas, bots, dispositivos, canales, historial y estadísticas.</li>
 *     <li>{@link #WRITE}: crear, editar, eliminar y sincronizar plantillas y configuraciones de canales.</li>
 *     <li>{@link #SEND}: enviar y reintentar notificaciones.</li>
 *     <li>{@link #ADMIN}: gestionar empresas (sólo otorgable por {@code SUPER_ADMIN} en claves globales).</li>
 * </ul>
 */
public enum McpScope {
    READ,
    WRITE,
    SEND,
    ADMIN
}
