package com.pablocoviza.assistant.application.settings;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Un chat de la web (docs/chat-web-api.md): el de Pablo o el de un cliente. business: su id, con el que cuenta el
 * gasto y las cuotas, como un negocio más. name, instructions y fallbackReply, como en una ficha. limitReply: la
 * respuesta fija al pasar una cuota. maxOutputTokens: lo largo que puede contestar (la web da más margen que
 * WhatsApp). maxMessageChars: longitud máxima de un mensaje. maxHistoryTurns y maxHistoryTurnChars: cuánto de la
 * conversación que manda el navegador llega a la IA. maxMessagesPerIpPerDay y maxMessagesPerDay: topes por IP
 * (seudonimizada) y del chat entero en un día. quotas: los de cada conversación (como los de un contacto) y el
 * presupuesto del mes. sharesBusiness: su id es el de un negocio de WhatsApp, y el chat es ese negocio: el mismo
 * presupuesto del mes y los mismos avisos, también al negocio (a ownerEmail, si lo tiene), lo gaste el canal que lo
 * gaste. Si no, el presupuesto es solo suyo y los avisos van solo al operador. country y metaPayer: los del
 * negocio de WhatsApp si lo es (para que la web y WhatsApp cuenten el presupuesto igual); si no, los valores por
 * defecto, que en un chat sin WhatsApp no cambian nada. stripOpeningExclamation: quita el signo que abre una
 * exclamación de lo que contesta la IA (el chat de Pablo: sus textos van sin él).
 */
public record WebChatSettings(
        BusinessId business,
        String name,
        String instructions,
        String fallbackReply,
        String limitReply,
        int maxOutputTokens,
        int maxMessageChars,
        int maxHistoryTurns,
        int maxHistoryTurnChars,
        int maxMessagesPerIpPerDay,
        int maxMessagesPerDay,
        QuotaLimits quotas,
        boolean sharesBusiness,
        String ownerEmail,
        String country,
        MetaPayer metaPayer,
        boolean stripOpeningExclamation) {

    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9]*(-[a-z0-9]+)*");

    public WebChatSettings {
        Objects.requireNonNull(business, "business");
        if (!validId(business.value())) {
            throw new IllegalArgumentException("Id de chat de la web no válido: " + business.value());
        }
        Objects.requireNonNull(quotas, "quotas");
        requireText(name, "name", business);
        requireText(instructions, "instructions", business);
        requireText(fallbackReply, "fallback-reply", business);
        requireText(limitReply, "limit-reply", business);
        if (maxOutputTokens <= 0 || maxMessageChars <= 0 || maxHistoryTurns < 0 || maxHistoryTurnChars <= 0
                || maxMessagesPerIpPerDay <= 0 || maxMessagesPerDay < maxMessagesPerIpPerDay) {
            throw new IllegalArgumentException("Límites del chat de la web " + business.value() + " no válidos");
        }
        country = country == null || country.isBlank() ? com.pablocoviza.assistant.domain.model.Business.DEFAULT_COUNTRY
                : country.strip().toUpperCase(java.util.Locale.ROOT);
        if (metaPayer == null) {
            metaPayer = MetaPayer.DEFAULT;
        }
    }

    public WebChatSettings(BusinessId business, String name, String instructions, String fallbackReply,
            String limitReply, int maxOutputTokens, int maxMessageChars, int maxHistoryTurns, int maxHistoryTurnChars,
            int maxMessagesPerIpPerDay, int maxMessagesPerDay, QuotaLimits quotas, boolean sharesBusiness,
            String ownerEmail) {
        this(business, name, instructions, fallbackReply, limitReply, maxOutputTokens, maxMessageChars, maxHistoryTurns,
                maxHistoryTurnChars, maxMessagesPerIpPerDay, maxMessagesPerDay, quotas, sharesBusiness, ownerEmail,
                null, null, false);
    }

    /**
     * El id de un chat: minúsculas, cifras y guiones, de 2 a 40 caracteres y empezando por una letra, para que valga
     * como BusinessId y como negocio del evento chat_web. Va en la ruta: /web/chat/{id}.
     */
    public static boolean validId(String id) {
        return id != null && id.length() >= 2 && id.length() <= 40 && ID.matcher(id).matches();
    }

    private static void requireText(String value, String field, BusinessId business) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Falta " + field + " en el chat de la web " + business.value());
        }
    }
}
