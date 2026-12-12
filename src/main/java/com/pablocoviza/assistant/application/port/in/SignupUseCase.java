package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.BusinessId;

/**
 * El alta de un negocio con Embedded Signup (docs/arquitectura.md, 3.4): comprobar su invitación al abrir la
 * página y, cuando el SDK de Facebook devuelve el code, canjearlo y dejar el negocio conectado. Si Meta no deja
 * terminar en su ventana, no hay code ni canje: la página lo avisa y queda rastro.
 */
public interface SignupUseCase {

    /** Si la invitación vale ahora mismo, y para qué negocio. */
    Check check(String invitation);

    /**
     * El alta entera: canjea el code por el token del negocio, lo comprueba, saca su WABA y su número (los del
     * navegador solo son una pista: si no cuadran, se rechaza), suscribe la app, registra el número (salvo que venga
     * de la app WhatsApp Business: ya lo está) y guarda el resultado. La invitación queda gastada solo si todo sale
     * bien: si el code caduca, se puede repetir.
     */
    Outcome complete(String invitation, String code, String wabaIdHint, String phoneNumberIdHint);

    /**
     * La ventana de Meta del alta se cerró sin devolver ningún code (el negocio la cerró, o Meta no le dejó seguir). La
     * página lo avisa con el paso en el que estaba (current_step del SDK) y el código de error de Meta (error_id), si
     * los dio; nunca su texto. Comprueba la invitación sin gastarla y, si vale, deja el evento alta del paso ventana (ya
     * sea cancelado o error_meta, con su código) y, si hubo código, avisa a Pablo una vez al día por negocio. Si no
     * vale, devuelve el problema y no deja nada. step: solo letras mayúsculas y guiones bajos (máx. 64), o null; errorId:
     * de 0 a 99999999, o null; lo que no cumpla se trata como si no hubiera venido.
     */
    Check windowClosed(String invitation, String step, Integer errorId);

    /**
     * Lista cerrada: es lo que ve la página y lo que va al evento alta. NUMERO_DE_OTRO_NEGOCIO (alta v2): el número
     * elegido ya es de otro negocio dado de alta.
     */
    enum Problem {
        INVITACION_INVALIDA, INVITACION_CADUCADA, INVITACION_USADA, CANJE_FALLIDO, TOKEN_INVALIDO, TOKEN_DE_OTRA_APP,
        SIN_PERMISOS, WABA_NO_CUADRA, NUMERO_NO_CUADRA, SUSCRIPCION_FALLIDA, GUARDADO_FALLIDO, NUMERO_DE_OTRO_NEGOCIO,
        /** Ya hay un canje en marcha con esta invitación (dos pestañas): se espera un minuto. */
        EN_CURSO,
        /** Demasiados canjes con esta invitación hoy: no se llama a Meta. */
        LIMITE
    }

    /** business, si la invitación vale; si no, problem dice por qué. */
    record Check(BusinessId business, Problem problem) {

        public boolean ok() {
            return problem == null;
        }
    }

    sealed interface Outcome {

        /** El negocio queda conectado. registered: si el número se registró; si no, registerErrorCode dice por qué. */
        record Done(BusinessId business, boolean registered, Integer registerErrorCode) implements Outcome {
        }

        /** Nada queda a medias: ni se gasta la invitación ni se guarda nada. */
        record Rejected(Problem problem, Integer metaErrorCode) implements Outcome {
        }
    }
}
