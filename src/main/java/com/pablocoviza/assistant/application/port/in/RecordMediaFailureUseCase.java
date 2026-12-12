package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.OrphanMediaFailure;

/**
 * Meta avisa de que no pudo descargar un medio y no se sabe de qué cliente es: no se contesta a nadie, solo se
 * cuenta para saber si esa forma del aviso llega.
 */
public interface RecordMediaFailureUseCase {

    void record(OrphanMediaFailure failure);
}
