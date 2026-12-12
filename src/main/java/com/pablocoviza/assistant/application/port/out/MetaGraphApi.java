package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessToken;
import java.util.List;
import java.util.Set;

/**
 * Lo que el alta de un negocio necesita de la Graph API de Meta (docs/arquitectura.md, 3.4): canjear el code de
 * Embedded Signup por el token del negocio, comprobar ese token, leer los números de su cuenta de WhatsApp
 * (WABA), saber si el número viene de la app WhatsApp Business, suscribir la app a sus webhooks y registrar el
 * número en la Cloud API. Cada fallo llega como GraphApiException, con el código de error de Meta y sin su cuerpo
 * (puede llevar el número del negocio).
 */
public interface MetaGraphApi {

    /** Canjea el code que devuelve Embedded Signup (caduca a los 30 s) por el token del negocio. */
    BusinessToken exchangeCode(String code);

    /** debug_token con el token de la app: si vale, de qué app es, sus permisos y a qué WABA llega. */
    TokenInfo debugToken(BusinessToken token);

    /** Los phone number ID de los números de la WABA, con el token del negocio. */
    List<String> phoneNumbersOf(String wabaId, BusinessToken token);

    /**
     * Si el número se usa también desde la app WhatsApp Business (coexistencia): los campos is_on_biz_app y
     * platform_type del número, con el token del negocio, como dice la guía de Meta para esos números (leída el
     * 28/10/2026).
     */
    PhoneNumberInfo phoneNumber(String phoneNumberId, BusinessToken token);

    /** Si la app ya está suscrita a los webhooks de la WABA. */
    boolean isAppSubscribed(String wabaId, BusinessToken token);

    /** Suscribe la app a los webhooks de la WABA; los campos (messages, smb_message_echoes) son los de la app. */
    void subscribeApp(String wabaId, BusinessToken token);

    /**
     * Registra el número en la Cloud API con ese PIN de verificación en dos pasos (6 cifras). Nunca con un número
     * que venga de la app WhatsApp Business: ya está registrado.
     */
    void registerNumber(String phoneNumberId, String pin, BusinessToken token);

    /**
     * onBusinessApp: el número se usa también desde la app WhatsApp Business (is_on_biz_app); platformType: lo que
     * dice Meta (CLOUD_API en esos números), o null si no lo da.
     */
    record PhoneNumberInfo(boolean onBusinessApp, String platformType) {
    }

    /**
     * Lo que dice debug_token de un token: si es válido, de qué app, sus permisos (scopes), las WABA a las que
     * llega (los target_ids de whatsapp_business_management y whatsapp_business_messaging; vacío si Meta no los
     * da) y cuándo caduca (segundos de epoch; 0 o null, nunca).
     */
    record TokenInfo(boolean valid, String appId, Set<String> scopes, Set<String> wabaIds, Long expiresAt) {

        public static final String MESSAGING = "whatsapp_business_messaging";
        public static final String MANAGEMENT = "whatsapp_business_management";

        public TokenInfo {
            scopes = scopes == null ? Set.of() : Set.copyOf(scopes);
            wabaIds = wabaIds == null ? Set.of() : Set.copyOf(wabaIds);
        }

        public boolean hasWhatsAppScopes() {
            return scopes.contains(MESSAGING) && scopes.contains(MANAGEMENT);
        }

        /** Si el token llega a esa WABA: sí cuando Meta no da la lista (no se puede negar), y si no, si está en ella. */
        public boolean reaches(String wabaId) {
            return wabaIds.isEmpty() || wabaIds.contains(wabaId);
        }
    }
}
