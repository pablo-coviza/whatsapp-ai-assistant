package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.domain.model.AccountIdSource;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AccountUpdate;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Saca los account_update de un webhook de Meta (coexistencia): solo del campo account_update, con la cuenta de
 * WhatsApp del negocio, la hora del aviso (entry.time), el evento y, en una desconexión, el motivo y quién la inició.
 *
 * <p>La cuenta, según la documentación de Meta («Onboard WhatsApp Business app users»): en los avisos de socio
 * (PARTNER_REMOVED, PARTNER_ADDED...) entry.id es la empresa del socio, la de Pablo, y la cuenta va en
 * value.waba_info.waba_id; en ACCOUNT_OFFBOARDED y ACCOUNT_RECONNECTED no hay waba_info y la cuenta es entry.id. Así
 * que se lee waba_info.waba_id si viene y, si no, entry.id. Hasta el 22/11/2026 se usaba siempre entry.id, y la primera
 * desconexión real quedó como de una cuenta sin negocio.
 *
 * <p>Lo que Meta añada y no se conozca (un evento, un motivo) no se descarta: el evento pasa a OTRO, y el motivo a
 * OTRO; un iniciador desconocido, a null. Nunca lee el teléfono (value.phone_number) ni nada más del cuerpo. Al log
 * solo va el nombre de un event que no se conoce, recortado y solo con [A-Z_]: sin él no se sabe qué manda Meta.
 */
public class AccountUpdateFromWebhookMapper {

    static final String FIELD = "account_update";
    /** Lo que se guarda del nombre de un event: lo justo para reconocerlo en el log. */
    static final int MAX_EVENT_LENGTH = 40;
    /** El año 9999: más allá no es una hora de Meta. */
    private static final long MAX_SECONDS = 253_402_300_799L;

    private static final Logger log = LoggerFactory.getLogger(AccountUpdateFromWebhookMapper.class);

    public List<AccountUpdate> accountUpdatesFrom(WebhookPayload payload) {
        List<AccountUpdate> result = new ArrayList<>();
        if (payload == null || payload.entry() == null) {
            return result;
        }
        for (WebhookPayload.Entry entry : payload.entry()) {
            if (entry == null || entry.changes() == null) {
                continue;
            }
            for (WebhookPayload.Change change : entry.changes()) {
                if (change == null || !FIELD.equals(change.field()) || change.value() == null) {
                    continue;
                }
                WebhookPayload.WabaInfo wabaInfo = change.value().wabaInfo();
                boolean fromWabaInfo = wabaInfo != null && wabaInfo.wabaId() != null && !wabaInfo.wabaId().isBlank();
                if (!fromWabaInfo && (entry.id() == null || entry.id().isBlank())) {
                    log.warn("account_update descartado: no trae el id de la cuenta ni en waba_info ni en la entrada");
                    continue;
                }
                AccountKind kind = kind(change.value().event());
                String event = eventName(change.value().event());
                if (kind == AccountKind.OTRO) {
                    log.info("account_update con un event que el asistente no conoce: event={}", event == null ? "-" : event);
                }
                WebhookPayload.DisconnectionInfo info = change.value().disconnectionInfo();
                result.add(new AccountUpdate(fromWabaInfo ? wabaInfo.wabaId().strip() : entry.id().strip(), kind,
                        info == null ? null : reason(info.reason()), info == null ? null : initiator(info.initiatedBy()),
                        time(entry.time()), fromWabaInfo ? AccountIdSource.WABA_INFO : AccountIdSource.ENTRY, event));
            }
        }
        return result;
    }

    /**
     * El nombre del event para el log: en mayúsculas, solo [A-Z_] y como mucho 40 caracteres, así que nada del cuerpo
     * (un teléfono, un texto) puede colarse por él. null si no queda nada.
     */
    private static String eventName(String event) {
        if (event == null) {
            return null;
        }
        StringBuilder name = new StringBuilder();
        String upper = event.strip().toUpperCase(Locale.ROOT);
        for (int i = 0; i < upper.length() && name.length() < MAX_EVENT_LENGTH; i++) {
            char c = upper.charAt(i);
            if ((c >= 'A' && c <= 'Z') || c == '_') {
                name.append(c);
            }
        }
        return name.isEmpty() ? null : name.toString();
    }

    /** entry.time en segundos Unix; si no viene o no es una fecha creíble, null (el servicio usa la de recibirlo). */
    private static Instant time(Long seconds) {
        return seconds == null || seconds <= 0 || seconds > MAX_SECONDS ? null : Instant.ofEpochSecond(seconds);
    }

    private static AccountKind kind(String event) {
        AccountKind kind = parse(AccountKind.class, event);
        return kind == null ? AccountKind.OTRO : kind;
    }

    private static DisconnectReason reason(String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        DisconnectReason parsed = parse(DisconnectReason.class, reason);
        return parsed == null ? DisconnectReason.OTRO : parsed;
    }

    private static Initiator initiator(String initiatedBy) {
        return parse(Initiator.class, initiatedBy);
    }

    /** El valor de Meta es el nombre del enum (PARTNER_REMOVED, USER...); el que no cuadra, null. */
    private static <E extends Enum<E>> E parse(Class<E> type, String value) {
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
