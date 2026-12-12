package com.pablocoviza.assistant.driven.gcp;

import com.google.api.client.json.webtoken.JsonWebSignature;
import com.google.auth.oauth2.TokenVerifier;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.driving.internal.TickAuthenticator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Comprueba un token OIDC de Google (el que manda Cloud Scheduler) con la librería de Google: firma con las claves
 * públicas de Google, emisor accounts.google.com, audiencia la del tick y caducidad; y, además, que lo firmó la
 * cuenta de servicio del planificador (claim email, verificado). El servicio es público (el webhook de Meta no se
 * autentica con Google), así que esta comprobación es la única puerta del tick.
 */
public class GoogleIdTokenAuthenticator implements TickAuthenticator {

    static final String ISSUER = "https://accounts.google.com";
    private static final Logger log = LoggerFactory.getLogger(GoogleIdTokenAuthenticator.class);

    private final TokenVerifier verifier;
    private final String caller;

    public GoogleIdTokenAuthenticator(String audience, String caller) {
        this(audience, caller, null);
    }

    /** certificatesLocation: de dónde leer las claves públicas (los tests ponen las suyas); null, las de Google. */
    public GoogleIdTokenAuthenticator(String audience, String caller, String certificatesLocation) {
        if (audience == null || audience.isBlank() || caller == null || caller.isBlank()) {
            throw new IllegalArgumentException("El tick necesita audiencia y cuenta que lo llama");
        }
        TokenVerifier.Builder builder = TokenVerifier.newBuilder().setAudience(audience).setIssuer(ISSUER);
        if (certificatesLocation != null) {
            builder.setCertificatesLocation(certificatesLocation);
        }
        this.verifier = builder.build();
        this.caller = caller;
    }

    @Override
    public boolean allows(String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank()) {
            return false;
        }
        try {
            JsonWebSignature token = verifier.verify(bearerToken);
            Object email = token.getPayload().get("email");
            Object verified = token.getPayload().get("email_verified");
            return caller.equals(email) && Boolean.TRUE.equals(verified);
        } catch (TokenVerifier.VerificationException | RuntimeException e) {
            // Firma, audiencia, emisor o caducidad que no cuadran, o un token que ni se puede leer: fuera.
            log.warn("Token del tick rechazado: {}", SafeErrors.describe(e));
            return false;
        }
    }
}
