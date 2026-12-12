package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import com.pablocoviza.assistant.application.settings.PrivacyKeys;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seudónimos y referencias sin datos personales (sección 3.6 de la
 * arquitectura). Se codifican en base64url de 16 bytes: caben en un id de
 * Firestore y casi nunca forman 9 dígitos seguidos, que es lo que busca la
 * revisión diaria de teléfonos en los logs.
 */
public class Pseudonymizer {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int SALT_BYTES = 32;
    private static final int OUTPUT_BYTES = 16;

    private final PrivacyKeys keys;
    private final ContactSaltRepository salts;
    private final SecureRandom random = new SecureRandom();

    public Pseudonymizer(PrivacyKeys keys, ContactSaltRepository salts) {
        this.keys = keys;
        this.salts = salts;
    }

    /** HMAC(clave del negocio, teléfono + sal del contacto). */
    public ContactPseudonym pseudonymOf(BusinessId business, ContactId contact) {
        byte[] phone = contact.phoneNumber().getBytes(StandardCharsets.UTF_8);
        byte[] newSalt = new byte[SALT_BYTES];
        random.nextBytes(newSalt);
        byte[] salt = salts.saltFor(encode(hmac(keys.lookupKey(), phone)), newSalt);
        byte[] input = Arrays.copyOf(phone, phone.length + salt.length);
        System.arraycopy(salt, 0, input, phone.length, salt.length);
        return new ContactPseudonym(encode(hmac(keys.businessKey(business), input)));
    }

    /**
     * Seudónimo de algo del chat de la web que no es un teléfono: la conversación (un id aleatorio del
     * navegador) o la IP con el día delante, para que no se enlace de un día a otro. HMAC(clave de búsqueda,
     * "web:" + valor): el prefijo lo separa de los teléfonos, que solo llevan dígitos.
     */
    public ContactPseudonym webPseudonymOf(String value) {
        return new ContactPseudonym(encode(hmac(keys.lookupKey(), ("web:" + value).getBytes(StandardCharsets.UTF_8))));
    }

    /** Referencia de un wamid, con la versión de la clave delante: "v1:...". */
    public String messageRef(String messageId) {
        return "v" + keys.messageKeyVersion() + ":"
                + encode(hmac(keys.messageKey(), messageId.getBytes(StandardCharsets.UTF_8)));
    }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(key, ALGORITHM));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("No se puede calcular el HMAC", e);
        }
    }

    private static String encode(byte[] digest) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(digest, OUTPUT_BYTES));
    }
}
