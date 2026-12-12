package com.pablocoviza.assistant.domain.model;

/**
 * De qué parte del account_update de Meta sale el id de la cuenta de WhatsApp del negocio: de value.waba_info.waba_id
 * (los avisos de socio, como PARTNER_REMOVED, donde entry.id es la empresa del socio) o de entry.id (ACCOUNT_OFFBOARDED
 * y ACCOUNT_RECONNECTED, que no traen waba_info).
 */
public enum AccountIdSource {
    WABA_INFO,
    ENTRY
}
