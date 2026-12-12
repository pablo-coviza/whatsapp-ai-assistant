package com.pablocoviza.assistant.domain.model;

/**
 * Por qué un mensaje pasa al negocio sin que lo vea la IA (plan C4, docs/plan-agente.md). Lista cerrada, que es lo
 * que llega a los avisos y a los eventos: nunca el texto.
 *
 * <ul>
 *   <li>PERSONA: el cliente pide hablar con una persona (la palabra PERSONA del aviso de IA, o una frase).</li>
 *   <li>QUEJA: una queja o una reclamación.</li>
 *   <li>INSULTO: malas formas.</li>
 *   <li>SALUD: un tema de salud (embarazo, alergias, medicación, la piel…): la IA ni contesta ni pregunta, y el
 *       evento de ese mensaje no lleva el seudónimo del contacto (I10: ningún dato de salud guardado).</li>
 * </ul>
 */
public enum HandoffReason {
    PERSONA,
    QUEJA,
    INSULTO,
    SALUD
}
