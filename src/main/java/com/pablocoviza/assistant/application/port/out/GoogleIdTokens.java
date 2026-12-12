package com.pablocoviza.assistant.application.port.out;

/**
 * Un token de identidad (id token OIDC) de Google de la propia aplicación, pedido para una audiencia: la prueba que la
 * aplicación le enseña a un tercero (hoy, AWS) para que sepa que es ella, sin ninguna clave fija. En Cloud Run lo firma
 * Google con la cuenta de servicio del asistente. El token es un secreto mientras vale: nunca se registra en logs.
 */
public interface GoogleIdTokens {

    /** Un token vigente para esa audiencia (el claim aud). Falla con una excepción sin datos del token. */
    String idToken(String audience);
}
