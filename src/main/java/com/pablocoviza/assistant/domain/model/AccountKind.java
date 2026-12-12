package com.pablocoviza.assistant.domain.model;

/**
 * Qué avisa Meta en un account_update sobre la cuenta de WhatsApp de un negocio (coexistencia). Lista cerrada, que es
 * lo que llega a los avisos y a los eventos: nunca el cuerpo del webhook.
 *
 * <ul>
 *   <li>PARTNER_REMOVED: se quitó al asistente como partner de la cuenta: el número se ha desconectado.</li>
 *   <li>ACCOUNT_OFFBOARDED: la cuenta se ha dado de baja de la plataforma: el número se ha desconectado.</li>
 *   <li>ACCOUNT_RECONNECTED: la cuenta se ha vuelto a conectar.</li>
 *   <li>OTRO: cualquier otro account_update, que no cambia nada.</li>
 * </ul>
 */
public enum AccountKind {
    PARTNER_REMOVED,
    ACCOUNT_OFFBOARDED,
    ACCOUNT_RECONNECTED,
    OTRO;

    /** Si este aviso es que el número se ha desconectado de la plataforma. */
    public boolean disconnects() {
        return this == PARTNER_REMOVED || this == ACCOUNT_OFFBOARDED;
    }
}
