package com.pablocoviza.assistant.driving.internal;

/** Quién puede llamar al tick: comprueba el token que trae la petición (Cloud Scheduler, con OIDC de Google). */
public interface TickAuthenticator {

    /** bearerToken: lo que va detrás de «Bearer » en Authorization, o null si no venía. */
    boolean allows(String bearerToken);
}
