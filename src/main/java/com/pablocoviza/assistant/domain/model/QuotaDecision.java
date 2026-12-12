package com.pablocoviza.assistant.domain.model;

public enum QuotaDecision {
    /** Respuesta normal. */
    REPLY,
    /** Presupuesto del mes agotado: respuesta más corta. */
    REPLY_SHORT,
    /** Pasado el tope duro del presupuesto: respuesta fija, sin IA. */
    CANNED_BUDGET,
    /**
     * En el número de la demo, pasado el tope del mes de todas las demos por contacto juntas con el negocio base
     * (docs/demo-por-contacto.md): respuesta fija, sin IA, como con el tope duro.
     */
    CANNED_DEMOS_TOTAL,
    /** Límite diario del contacto superado: no se contesta. */
    DO_NOT_REPLY
}
