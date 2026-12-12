package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.RecordAccountUpdateUseCase;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountResult;
import com.pablocoviza.assistant.domain.model.AccountDisconnection;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AccountUpdate;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un account_update de Meta (coexistencia): el número de un negocio se desconecta de la plataforma (PARTNER_REMOVED:
 * el negocio quitó al asistente desde su app; ACCOUNT_OFFBOARDED: cambio de dispositivo o baja del número) o se
 * vuelve a conectar (ACCOUNT_RECONNECTED). Une la cuenta de WhatsApp (waba-id de la ficha) con su negocio:
 *
 * <ul>
 *   <li>Una desconexión se anota (la atención deja de contestar en ese número), avisa a Pablo y, una vez al día, al
 *       negocio. Un segundo aviso el mismo día no repite los correos, pero sí sobrescribe lo anotado.</li>
 *   <li>Una reconexión quita lo anotado y avisa a Pablo.</li>
 *   <li>Un aviso con una hora (entry.time de Meta; si no viene, la de recibirlo) anterior a la del último procesado de
 *       ese negocio se ignora, sin avisos: un PARTNER_REMOVED viejo reenviado después de la reconexión no vuelve a
 *       callar el número.</li>
 *   <li>Cualquier otro account_update (OTRO) solo deja su evento.</li>
 *   <li>Una cuenta que no es de ningún negocio de la ficha, o de más de uno, no toca nada y avisa a Pablo.</li>
 * </ul>
 *
 * Es idempotente: Meta puede reenviar el aviso. Si el almacén falla la excepción sube, el webhook devuelve 500 y Meta
 * reintenta (con la misma hora, así que el reintento no se toma por viejo); los avisos van detrás de una marca por día
 * (la del día de proceso), así que el reintento no los duplica. Ni el id de la cuenta ni el teléfono salen en avisos
 * ni eventos. Al log solo va el id de una cuenta que no es de ningún negocio (sin él no hay forma de saber qué ha
 * llegado, como pasó el 22/11/2026), en grupos de cuatro dígitos; el teléfono, nunca.
 */
public class AccountUpdateService implements RecordAccountUpdateUseCase {

    private static final Logger log = LoggerFactory.getLogger(AccountUpdateService.class);

    private final BusinessRepository businesses;
    private final AccountDisconnectionRepository disconnections;
    private final UsageRepository usage;
    private final OperatorNotifier operatorNotifier;
    private final BusinessNotifier businessNotifier;
    private final AttentionTelemetry telemetry;
    private final Clock clock;

    public AccountUpdateService(BusinessRepository businesses, AccountDisconnectionRepository disconnections,
            UsageRepository usage, OperatorNotifier operatorNotifier, BusinessNotifier businessNotifier,
            AttentionTelemetry telemetry, Clock clock) {
        this.businesses = businesses;
        this.disconnections = disconnections;
        this.usage = usage;
        this.operatorNotifier = operatorNotifier;
        this.businessNotifier = businessNotifier;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    @Override
    public void record(AccountUpdate update) {
        List<Business> found = businesses.findByWabaId(update.wabaId());
        if (found.isEmpty()) {
            unmatched(update);
        } else if (found.size() > 1) {
            ambiguous(update, found);
        } else {
            matched(update, found.getFirst());
        }
    }

    private void matched(AccountUpdate update, Business business) {
        AccountResult result;
        Instant at = eventTime(update);
        switch (update.kind()) {
            case PARTNER_REMOVED, ACCOUNT_OFFBOARDED -> {
                // Un aviso más viejo que el último procesado (reenviado tarde o desordenado) no toca nada ni avisa.
                if (disconnections.record(business.id(),
                        new AccountDisconnection(update.kind(), update.reason(), update.initiatedBy(), at))) {
                    if (markOnce("cuenta:%s:%s:%s", business.id().value(), kindName(update.kind()), today())) {
                        operatorNotifier.notify(OperatorNotice.numberDisconnected(business, disconnectedText(update)));
                    }
                    if (markOnce("cuenta-negocio:%s:%s", business.id().value(), today())) {
                        businessNotifier.notify(business,
                                new BusinessNotice.AssistantDisconnected(update.initiatedBy(), update.reason()));
                    }
                    result = AccountResult.REGISTRADO;
                } else {
                    result = AccountResult.IGNORADO;
                }
            }
            case ACCOUNT_RECONNECTED -> {
                if (disconnections.reconnect(business.id(), at)) {
                    if (markOnce("cuenta:%s:%s:%s", business.id().value(), kindName(update.kind()), today())) {
                        operatorNotifier.notify(OperatorNotice.numberReconnected(business,
                                "El WhatsApp del negocio se ha vuelto a conectar: el asistente vuelve a contestar en su número."));
                    }
                    result = AccountResult.REANUDADO;
                } else {
                    result = AccountResult.IGNORADO;
                }
            }
            default -> result = AccountResult.IGNORADO;
        }
        telemetry.record(new AccountEvent(business.id(), update.kind(), update.reason(), update.initiatedBy(), result));
    }

    /**
     * La hora con la que se ordena el aviso: la que manda Meta (entry.time) o, si no viene, la de recibirlo. Una hora de
     * Meta en el futuro (reloj adelantado) se toma como la de recibirlo: si no, dejaría ignorados los avisos siguientes.
     */
    private Instant eventTime(AccountUpdate update) {
        Instant now = clock.instant();
        return update.at() == null || update.at().isAfter(now) ? now : update.at();
    }

    /** La cuenta no está en ninguna ficha: falta su waba-id o es de un negocio que no es de Pablo. Un aviso al día por tipo. */
    private void unmatched(AccountUpdate update) {
        // Siempre, no una vez al día como el correo: qué id llegó, de dónde salió y con qué event.
        log.warn("account_update de una cuenta sin negocio: cuenta={} origen={} event={}", SafeIds.grouped(update.wabaId()),
                update.source().name().toLowerCase(Locale.ROOT), update.event() == null ? "-" : update.event());
        if (markOnce("cuenta-sin-negocio:%s:%s", kindName(update.kind()), today())) {
            operatorNotifier.notify(OperatorNotice.accountUnmatched(
                    "Meta ha avisado de un cambio (" + kindName(update.kind()) + ") en una cuenta que no es de ningún negocio"
                            + " de la ficha. No se ha tocado nada.\n\n"
                            + "Si es de un negocio dado de alta, a su ficha le falta el waba-id o está mal: míralo en"
                            + " assistant-businesses."));
        }
        telemetry.record(new AccountEvent(null, update.kind(), update.reason(), update.initiatedBy(), AccountResult.SIN_NEGOCIO));
    }

    /** Dos fichas con el mismo waba-id: no se sabe de cuál es el aviso, así que no se toca ninguna. */
    private void ambiguous(AccountUpdate update, List<Business> found) {
        if (markOnce("cuenta-varios:%s:%s", kindName(update.kind()), today())) {
            String ids = found.stream().map(b -> b.id().value()).sorted().collect(Collectors.joining(", "));
            operatorNotifier.notify(OperatorNotice.accountAmbiguous(
                    "Meta ha avisado de un cambio (" + kindName(update.kind()) + ") en una cuenta que es de varios negocios"
                            + " de la ficha: " + ids + ". No se ha tocado ninguno.\n\n"
                            + "Cada negocio tiene que tener su propio waba-id: míralo en assistant-businesses."));
        }
        telemetry.record(new AccountEvent(null, update.kind(), update.reason(), update.initiatedBy(),
                AccountResult.VARIOS_NEGOCIOS));
    }

    /** Qué ha pasado, el motivo si Meta lo dijo, qué significa y qué hacer. Sin nombres ni ids de Meta. */
    private static String disconnectedText(AccountUpdate update) {
        String who = update.initiatedBy() == null
                ? "El número del negocio se ha desconectado de la plataforma."
                : update.initiatedBy() == Initiator.USER
                        ? "El negocio ha desconectado su WhatsApp de la plataforma desde su app."
                        : "WhatsApp ha desconectado el número del negocio de la plataforma.";
        String why = update.reason() == null ? "" : " Motivo: " + update.reason().inWords() + ".";
        return who + why + "\n\n"
                + "El asistente ya no contesta en ese número, con ningún cliente, hasta que se vuelva a conectar.\n\n"
                + "Escribe al negocio para saber qué ha pasado. Para reconectarlo, desde su app: Ajustes > Cuenta >"
                + " Plataforma para empresas.";
    }

    /** Una vez por clave. Si el almacén falla, la excepción sube: el reintento de Meta repite lo que falte. */
    private boolean markOnce(String format, Object... args) {
        return usage.markOnce(format.formatted(args));
    }

    private String today() {
        return clock.instant().atZone(ZoneOffset.UTC).toLocalDate().toString();
    }

    private static String kindName(AccountKind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }
}
