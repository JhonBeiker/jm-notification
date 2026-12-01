package com.jmcode.notification.migration.dto;

/**
 * Comportamiento al importar un registro cuya clave natural ya existe en la BD destino.
 */
public enum ConflictStrategy {
    /** Crea si no existe; actualiza si ya existe. */
    UPSERT,
    /** Crea si no existe; ignora el registro del JSON si ya existe. */
    SKIP,
    /** Falla con 409 Conflict (y revierte la transacción) si algún registro ya existe. */
    FAIL
}
