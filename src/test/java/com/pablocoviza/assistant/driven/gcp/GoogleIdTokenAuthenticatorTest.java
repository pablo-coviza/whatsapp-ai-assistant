package com.pablocoviza.assistant.driven.gcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.google.api.client.json.gson.GsonFactory;
import com.google.api.client.json.webtoken.JsonWebSignature;
import com.google.api.client.json.webtoken.JsonWebToken;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Con la librería real de Google y las claves públicas servidas por un servidor local (JWKS): un token firmado con
 * la clave buena, para la audiencia del tick y de la cuenta del planificador, pasa; cualquier otra cosa, no.
 */
class GoogleIdTokenAuthenticatorTest {

    private static final String AUDIENCE = "wa-entrada-tick";
    private static final String CALLER = "sa-wa-entrada-tick@acme-wa-prd.iam.gserviceaccount.com";

    private final StubHttpServer server = new StubHttpServer();
    private KeyPair keys;
    private KeyPair others;
    private GoogleIdTokenAuthenticator authenticator;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        keys = generator.generateKeyPair();
        others = generator.generateKeyPair();
        server.route("GET", "/certs", 200, jwks((RSAPublicKey) keys.getPublic()));
        authenticator = new GoogleIdTokenAuthenticator(AUDIENCE, CALLER, server.baseUrl() + "/certs");
    }

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void pasaElTokenDeLaCuentaDelPlanificadorParaLaAudienciaDelTick() throws Exception {
        assertThat(authenticator.allows(token(keys, AUDIENCE, CALLER, true, 300))).isTrue();
    }

    @Test
    void rechazaLoDemas() throws Exception {
        assertThat(authenticator.allows(null)).isFalse();
        assertThat(authenticator.allows("")).isFalse();
        assertThat(authenticator.allows("no.es.un.token")).isFalse();
        assertThat(authenticator.allows(token(others, AUDIENCE, CALLER, true, 300))).as("otra clave").isFalse();
        assertThat(authenticator.allows(token(keys, "otra-audiencia", CALLER, true, 300))).as("otra audiencia").isFalse();
        assertThat(authenticator.allows(token(keys, AUDIENCE, "otra@acme-wa-prd.iam.gserviceaccount.com", true, 300)))
                .as("otra cuenta").isFalse();
        assertThat(authenticator.allows(token(keys, AUDIENCE, CALLER, false, 300))).as("correo sin verificar").isFalse();
        assertThat(authenticator.allows(token(keys, AUDIENCE, CALLER, true, -300))).as("caducado").isFalse();
    }

    @Test
    void sinAudienciaOSinCuentaNoSeConstruye() {
        assertThatThrownBy(() -> new GoogleIdTokenAuthenticator("", CALLER)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new GoogleIdTokenAuthenticator(AUDIENCE, null)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String token(KeyPair pair, String audience, String email, boolean verified, long secondsToExpiry)
            throws Exception {
        long now = System.currentTimeMillis() / 1000;
        JsonWebSignature.Header header = new JsonWebSignature.Header().setAlgorithm("RS256").setType("JWT").setKeyId("k1");
        JsonWebToken.Payload payload = new JsonWebToken.Payload()
                .setIssuer(GoogleIdTokenAuthenticator.ISSUER)
                .setAudience(audience)
                .setSubject("123456789012345678901")
                .setIssuedAtTimeSeconds(now - 60)
                .setExpirationTimeSeconds(now + secondsToExpiry);
        payload.set("email", email);
        payload.set("email_verified", verified);
        payload.set("azp", email);
        return JsonWebSignature.signUsingRsaSha256((RSAPrivateKey) pair.getPrivate(), GsonFactory.getDefaultInstance(),
                header, payload);
    }

    /** Las claves públicas como las sirve Google (RFC 7517), con la única clave con la que se firma. */
    private static String jwks(RSAPublicKey key) throws Exception {
        Base64.Encoder base64 = Base64.getUrlEncoder().withoutPadding();
        Map<String, Object> jwk = Map.of("kty", "RSA", "alg", "RS256", "use", "sig", "kid", "k1",
                "n", base64.encodeToString(unsigned(key.getModulus().toByteArray())),
                "e", base64.encodeToString(unsigned(key.getPublicExponent().toByteArray())));
        return GsonFactory.getDefaultInstance().toString(Map.of("keys", java.util.List.of(jwk)));
    }

    private static byte[] unsigned(byte[] bytes) {
        return bytes.length > 1 && bytes[0] == 0 ? java.util.Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
    }
}
