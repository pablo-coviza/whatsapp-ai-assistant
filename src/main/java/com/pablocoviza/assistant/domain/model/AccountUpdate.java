package com.pablocoviza.assistant.domain.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Un account_update de Meta sobre una cuenta de WhatsApp (coexistencia): qué ha pasado y, si es una desconexión,
 * por qué y quién la inició. wabaId es el id de la cuenta de WhatsApp del negocio y solo sirve para buscarlo: no va a
 * ningún evento ni aviso, y al log solo cuando la cuenta no es de ningún negocio. source dice de dónde salió ese id:
 * de value.waba_info.waba_id (PARTNER_REMOVED y los demás avisos de socio, donde entry.id es la empresa del socio) o
 * de entry.id (ACCOUNT_OFFBOARDED y ACCOUNT_RECONNECTED). event es el nombre del event tal como lo mandó Meta, ya
 * recortado a 40 caracteres y solo con [A-Z_], para el log; null si no venía. reason e initiatedBy, null si Meta no
 * los dice. El teléfono del aviso no se lee. at: la hora del aviso según Meta (entry.time del webhook, en segundos),
 * con la que se ordenan los avisos de un mismo negocio; null si Meta no la manda.
 */
public record AccountUpdate(String wabaId, AccountKind kind, DisconnectReason reason, Initiator initiatedBy, Instant at,
        AccountIdSource source, String event) {

    public AccountUpdate {
        Objects.requireNonNull(wabaId, "wabaId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(source, "source");
    }

    /** Un aviso con la cuenta en entry.id y el event con el nombre de su tipo (ninguno si es OTRO). */
    public AccountUpdate(String wabaId, AccountKind kind, DisconnectReason reason, Initiator initiatedBy, Instant at) {
        this(wabaId, kind, reason, initiatedBy, at, AccountIdSource.ENTRY, kind == AccountKind.OTRO ? null : kind.name());
    }

    /** Lo mismo, sin hora de Meta. */
    public AccountUpdate(String wabaId, AccountKind kind, DisconnectReason reason, Initiator initiatedBy) {
        this(wabaId, kind, reason, initiatedBy, null);
    }
}
