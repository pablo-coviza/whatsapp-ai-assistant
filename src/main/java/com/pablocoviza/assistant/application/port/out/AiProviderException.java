package com.pablocoviza.assistant.application.port.out;

/** Fallo de un proveedor de IA, con su clase para la telemetría. El mensaje nunca lleva datos del cliente. */
public class AiProviderException extends RuntimeException {

    /** Cómo falló la llamada. */
    public enum Kind { TIMEOUT, LIMITE, ERROR_SERVIDOR, ERROR_CLIENTE, RECHAZO, VACIA, ERROR }

    private final Kind kind;

    public AiProviderException(Kind kind, String message, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }

    public AiProviderException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public AiProviderException(String message) {
        this(Kind.ERROR, message);
    }

    public Kind kind() {
        return kind;
    }

    /** Clase según el código HTTP de la respuesta del proveedor. */
    public static Kind kindOfStatus(int status) {
        if (status == 429) {
            return Kind.LIMITE;
        }
        if (status == 408 || status == 504) {
            return Kind.TIMEOUT;
        }
        return status >= 500 ? Kind.ERROR_SERVIDOR : status >= 400 ? Kind.ERROR_CLIENTE : Kind.ERROR;
    }
}
