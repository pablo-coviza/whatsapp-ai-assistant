package com.pablocoviza.assistant.application.port.out;

/**
 * Un fallo de la Graph API de Meta, clasificado y con el código de error de Meta si lo dio. Sin mensaje ni causa:
 * el cuerpo de Meta puede llevar el número del negocio o el token, y no debe llegar a los logs.
 */
public class GraphApiException extends RuntimeException {

    public enum Kind { ERROR_CLIENTE, ERROR_SERVIDOR, TIMEOUT, RESPUESTA_INESPERADA, ERROR }

    private final Kind kind;
    private final Integer metaErrorCode;

    public GraphApiException(Kind kind, Integer metaErrorCode) {
        super(null, null, false, false);
        this.kind = kind;
        this.metaErrorCode = metaErrorCode;
    }

    public Kind kind() {
        return kind;
    }

    public Integer metaErrorCode() {
        return metaErrorCode;
    }

    @Override
    public String toString() {
        return "GraphApiException[" + kind + (metaErrorCode == null ? "" : ", " + metaErrorCode) + "]";
    }
}
