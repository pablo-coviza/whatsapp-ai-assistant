package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * Meta avisa de que no pudo descargar un medio (error 131052), pero el aviso llega sin id o sin remitente: no se
 * sabe a quién contestar. Solo se conoce el número del negocio que lo recibió.
 */
public record OrphanMediaFailure(String phoneNumberId) {

    /** El código de Meta: no pudo descargar el medio que mandó el cliente (docs/voz/01-hechos.md, apartado 3). */
    public static final int META_ERROR_CODE = 131052;

    public OrphanMediaFailure {
        Objects.requireNonNull(phoneNumberId, "phoneNumberId");
    }
}
