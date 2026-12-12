package com.pablocoviza.assistant.application.service.panel;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Los dos tokens del panel (docs/panel-negocio.md, 2): el enlace mágico («p1.&lt;negocio&gt;.&lt;caduca&gt;.&lt;nonce&gt;.&lt;firma&gt;»,
 * 15 minutos, de un solo uso con la marca panel:&lt;negocio&gt;:&lt;nonce&gt;) y la sesión («s1.…», 8 horas, que la página
 * guarda en la pestaña y manda en Authorization). Misma firma que las invitaciones (HMAC-SHA256 en base64url) pero
 * con su propia clave y sus propios prefijos: un enlace del panel nunca vale como invitación ni una sesión como enlace.
 */
public final class PanelLinks {

    public static final int MIN_KEY_BYTES = 32;
    public static final Duration LINK_VALIDITY = Duration.ofMinutes(15);
    public static final Duration SESSION_VALIDITY = Duration.ofHours(8);

    private static final Pattern TOKEN = Pattern.compile(
            "(p1|s1)\\.([a-z][a-z0-9-]{1,39})\\.([0-9]{1,12})\\.([A-Za-z0-9_-]{11})\\.([A-Za-z0-9_-]{43})");
    private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final byte[] key;

    public PanelLinks(byte[] key) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException("La clave del panel tiene que tener 32 bytes o más");
        }
        this.key = key.clone();
    }

    public String link(BusinessId business, Instant expiresAt) {
        return create(Kind.LINK, business, expiresAt, nonce());
    }

    public String session(BusinessId business, Instant expiresAt) {
        return create(Kind.SESSION, business, expiresAt, nonce());
    }

    String create(Kind kind, BusinessId business, Instant expiresAt, String nonce) {
        String payload = kind.prefix + "." + business.value() + "." + expiresAt.getEpochSecond() + "." + nonce;
        String token = payload + "." + BASE64.encodeToString(sign(payload));
        if (!TOKEN.matcher(token).matches()) {
            throw new IllegalArgumentException("Token del panel con una forma que no vale");
        }
        return token;
    }

    /** El token si tiene la forma y la firma correctas y es del tipo pedido; la caducidad la mira quien lo usa. */
    public Optional<Token> parse(Kind kind, String token) {
        if (token == null) {
            return Optional.empty();
        }
        String stripped = token.strip();
        Matcher m = TOKEN.matcher(stripped);
        if (!m.matches() || !m.group(1).equals(kind.prefix)) {
            return Optional.empty();
        }
        String payload = stripped.substring(0, stripped.lastIndexOf('.'));
        byte[] given;
        try {
            given = Base64.getUrlDecoder().decode(m.group(5));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(sign(payload), given)) {
            return Optional.empty();
        }
        return Optional.of(new Token(kind, new BusinessId(m.group(2)), Instant.ofEpochSecond(Long.parseLong(m.group(3))),
                m.group(4)));
    }

    private static String nonce() {
        byte[] bytes = new byte[8];
        RANDOM.nextBytes(bytes);
        return BASE64.encodeToString(bytes);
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

    public enum Kind {
        LINK("p1"), SESSION("s1");

        final String prefix;

        Kind(String prefix) {
            this.prefix = prefix;
        }
    }

    /** Un token válido: de qué negocio, cuándo caduca y su nonce (en el enlace, la marca de uso único). */
    public record Token(Kind kind, BusinessId business, Instant expiresAt, String nonce) {

        public boolean expired(Instant now) {
            return !expiresAt.isAfter(now);
        }

        public String usageKey() {
            return "panel:" + business.value() + ":" + nonce;
        }
    }
}
