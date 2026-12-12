package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.BusinessEcho;

/**
 * El negocio ha contestado a mano a un cliente: el asistente se aparta de ese
 * chat durante la ventana de silencio del negocio.
 */
public interface RecordBusinessEchoUseCase {

    void record(BusinessEcho echo);
}
