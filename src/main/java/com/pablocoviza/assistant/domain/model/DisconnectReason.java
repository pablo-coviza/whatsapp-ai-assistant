package com.pablocoviza.assistant.domain.model;

/**
 * El motivo de una desconexión del número, tal como lo da Meta en el account_update. Lista cerrada: OTRO recoge los
 * que Meta añada y la lista no conozca.
 */
public enum DisconnectReason {
    ACCOUNT_DISCONNECTED("se ha desconectado la cuenta"),
    BUSINESS_DOWNGRADE("se ha pasado de WhatsApp Business a WhatsApp normal"),
    CHANGE_NUMBER("se ha cambiado de número"),
    COMPANION_INACTIVITY("un dispositivo vinculado lleva demasiado tiempo sin conectarse"),
    PRIMARY_INACTIVITY("la app de WhatsApp Business lleva demasiado tiempo sin abrirse en el móvil"),
    USER_RE_REGISTERED("el número se ha vuelto a registrar en WhatsApp"),
    OTRO("WhatsApp no ha dicho el motivo");

    private final String inWords;

    DisconnectReason(String inWords) {
        this.inWords = inWords;
    }

    /**
     * El motivo en una frase para los avisos, sin sujeto, que sirve igual para hablarle a Pablo que al negocio.
     * Provisional hasta ver una desconexión de verdad.
     */
    public String inWords() {
        return inWords;
    }
}
