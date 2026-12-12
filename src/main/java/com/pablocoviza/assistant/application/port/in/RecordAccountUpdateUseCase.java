package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.AccountUpdate;

/**
 * Meta avisa de un cambio en la cuenta de WhatsApp de un negocio (account_update, coexistencia): su número se
 * desconecta de la plataforma o se vuelve a conectar. Es idempotente: Meta puede reenviar el aviso, y si algo falla la
 * excepción sube para que el webhook devuelva 500 y Meta lo reintente.
 */
public interface RecordAccountUpdateUseCase {

    void record(AccountUpdate update);
}
