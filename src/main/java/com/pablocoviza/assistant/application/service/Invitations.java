package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Las invitaciones al alta (docs/arquitectura.md, 3.4: «invitación firmada con HMAC, de un solo uso y válida 7 días»).
 * Una invitación es «v1.&lt;negocio&gt;.&lt;país&gt;.&lt;caduca&gt;.&lt;nonce&gt;.&lt;firma&gt;»: el id del negocio
 * (nunca datos de personas), su país (código ISO), cuándo caduca (segundos de epoch), 8 bytes aleatorios y el
 * HMAC-SHA256 de todo lo anterior con la clave de invitaciones, en base64url sin relleno. La crea
 * infra/scripts/alta-negocio-prd.sh con la misma clave (assistant.signup.invitation-key), y aquí se comprueba. El
 * uso único lo lleva SignupService con la marca signup:&lt;negocio&gt;:&lt;nonce&gt;.
 */
public final class Invitations {

    public static final int MIN_KEY_BYTES = 32;
    private static final Pattern TOKEN = Pattern.compile(
            "v1\\.([a-z][a-z0-9-]{1,39})\\.([A-Z]{2})\\.([0-9]{1,12})\\.([A-Za-z0-9_-]{11})\\.([A-Za-z0-9_-]{43})");
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    public Invitations(byte[] key) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("La clave de invitaciones tiene que tener 32 bytes o más");
        }
        this.key = key.clone();
    }

    /** Una invitación nueva para ese negocio, con un nonce aleatorio. */
    public String create(BusinessId business, String country, Instant expiresAt) {
        byte[] nonce = new byte[8];
        RANDOM.nextBytes(nonce);
        return create(business, country, expiresAt, BASE64.encodeToString(nonce));
    }

    public String create(BusinessId business, String country, Instant expiresAt, String nonce) {
        String payload = "v1." + business.value() + "." + country + "." + expiresAt.getEpochSecond() + "." + nonce;
        String token = payload + "." + BASE64.encodeToString(sign(payload));
        if (!TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("Invitación con una forma que no vale");
        }
        return token;
    }

    /** La invitación si tiene la forma y la firma correctas; la caducidad la mira quien la usa. */
    public Optional<Invitation> parse(String token) {
        if (token == null) {
            return Optional.empty();
        }
        Matcher m = TOKEN.matcher(token.strip());
        if (!m.matches()) {
            return Optional.empty();
        }
        String payload = token.strip().substring(0, token.strip().lastIndexOf('.'));
        byte[] expected = sign(payload);
        byte[] given;
        try {
            given = Base64.getUrlDecoder().decode(m.group(5));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(expected, given)) {
            return Optional.empty();
        }
        return Optional.of(new Invitation(new BusinessId(m.group(1)), m.group(2),
                Instant.ofEpochSecond(Long.parseLong(m.group(3))), m.group(4)));
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 no disponible", e);
        }
    }

    /** Una invitación válida: a qué negocio y país da de alta, cuándo caduca y su nonce (la marca de uso único). */
    public record Invitation(BusinessId business, String country, Instant expiresAt, String nonce) {

        public boolean expired(Instant now) {
            return !expiresAt.isAfter(now);
        }

        /** La clave de la marca de uso único (UsageRepository.markOnce). */
        public String usageKey() {
            return "signup:" + business.value() + ":" + nonce;
        }
    }
}
