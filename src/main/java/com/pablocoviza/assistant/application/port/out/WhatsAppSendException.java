package com.pablocoviza.assistant.application.port.out;

/**
 * Fallo al enviar por la Cloud API. Nunca lleva el cuerpo de la respuesta de
 * Meta, que puede traer el teléfono: solo la clase y el código de error.
 */
public class WhatsAppSendException extends RuntimeException {

    /** Cómo falló el envío. */
    public enum Kind { ERROR_CLIENTE, ERROR_SERVIDOR, TIMEOUT, ERROR }

    private final Kind kind;
    private final Integer metaErrorCode;

    public WhatsAppSendException(Kind kind, Integer metaErrorCode, Throwable cause) {
        super("Envío a WhatsApp fallido: " + kind + (metaErrorCode == null ? "" : " (código " + metaErrorCode + ")"), cause);
        this.kind = kind;
        this.metaErrorCode = metaErrorCode;
    }

    public Kind kind() {
        return kind;
    }

    /** Código de error de Meta (por ejemplo 131047), o null si no vino. */
    public Integer metaErrorCode() {
        return metaErrorCode;
    }
}
