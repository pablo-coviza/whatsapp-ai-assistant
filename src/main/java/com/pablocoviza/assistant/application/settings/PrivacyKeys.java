package com.pablocoviza.assistant.application.settings;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Claves de privacidad, de 32 bytes o más:
 * <ul>
 *   <li>lookupKey: id del documento de la sal de cada contacto;</li>
 *   <li>messageKey y messageKeyVersion: referencia de cada wamid, que lleva el teléfono dentro;</li>
 *   <li>businessKeys: una por negocio para el seudónimo. Se destruye al terminar el contrato;</li>
 *   <li>demoBase: el negocio de la demo pública, o null. Los negocios virtuales de la demo por contacto
 *   («demo-lola», docs/demo-por-contacto.md) no tienen clave propia: la suya es HMAC-SHA256(clave de la base, id).
 *   Así no hay claves nuevas que guardar y, al destruir la de la base, también se destruyen las de sus demos.</li>
 * </ul>
 */
public record PrivacyKeys(byte[] lookupKey, byte[] messageKey, int messageKeyVersion, Map<BusinessId, byte[]> businessKeys,
        BusinessId demoBase) {

    static final int MIN_KEY_BYTES = 32;
    private static final String ALGORITHM = "HmacSHA256";

    /** Sin demo por contacto: solo las claves de los negocios configurados. */
    public PrivacyKeys(byte[] lookupKey, byte[] messageKey, int messageKeyVersion, Map<BusinessId, byte[]> businessKeys) {
        this(lookupKey, messageKey, messageKeyVersion, businessKeys, null);
    }

    public PrivacyKeys {
        requireStrong(lookupKey, "lookupKey");
        requireStrong(messageKey, "messageKey");
        if (messageKeyVersion < 1) {
            throw new IllegalArgumentException("messageKeyVersion empieza en 1");
        }
        Objects.requireNonNull(businessKeys, "businessKeys");
        businessKeys.forEach((business, key) -> requireStrong(key, "clave del negocio " + business.value()));
        businessKeys = Map.copyOf(businessKeys);
        if (demoBase != null && !businessKeys.containsKey(demoBase)) {
            throw new IllegalArgumentException("El negocio base de la demo " + demoBase.value() + " no tiene clave de seudónimo");
        }
    }

    /**
     * La clave de seudónimo del negocio: la suya, o, si es un negocio virtual de la demo («demo-…») y hay negocio base,
     * la derivada de la de la base. Cualquier otro sin clave es un error.
     */
    public byte[] businessKey(BusinessId business) {
        byte[] key = businessKeys.get(business);
        if (key != null) {
            return key;
        }
        if (demoBase != null && business.value().startsWith(DemoProfile.BUSINESS_PREFIX)) {
            return hmac(businessKeys.get(demoBase), business.value().getBytes(StandardCharsets.UTF_8));
        }
        // Se valida al arrancar que cada negocio tiene clave; esto no debería pasar.
        throw new IllegalStateException("Sin clave de seudónimo para el negocio " + business.value());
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

    private static void requireStrong(byte[] key, String name) {
        if (key == null || key.length < MIN_KEY_BYTES) {
            throw new IllegalArgumentException(name + " debe tener al menos " + MIN_KEY_BYTES + " bytes");
        }
    }
}
