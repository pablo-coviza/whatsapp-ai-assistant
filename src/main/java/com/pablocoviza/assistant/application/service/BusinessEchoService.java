package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.RecordBusinessEchoUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PauseKind;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessEcho;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Un eco del negocio (smb_message_echoes) pausa el asistente con ese contacto
 * durante la ventana de silencio del negocio, contada desde el timestamp del
 * eco (nunca desde el futuro) y sin acortar nunca una pausa más larga. Es
 * idempotente: Meta puede reenviar el eco y se obtiene la misma pausa.
 *
 * <p>Meta solo manda eco de lo que se envía desde la app o un dispositivo
 * vinculado, no de lo que envía la API. Por si acaso, un eco cuyo id es un
 * mensaje que mandó el propio asistente (registrado al enviarlo) no pausa.
 * No se lee ni se guarda el texto.
 */
public class BusinessEchoService implements RecordBusinessEchoUseCase {

    private static final Logger log = LoggerFactory.getLogger(BusinessEchoService.class);

    private final BusinessRepository businesses;
    private final Pseudonymizer pseudonymizer;
    private final ProcessedMessageRepository processedMessages;
    private final ContactPauseRepository pauses;
    private final Clock clock;
    private final AttentionTelemetry telemetry;

    public BusinessEchoService(BusinessRepository businesses, Pseudonymizer pseudonymizer,
            ProcessedMessageRepository processedMessages, ContactPauseRepository pauses, Clock clock,
            AttentionTelemetry telemetry) {
        this.businesses = businesses;
        this.pseudonymizer = pseudonymizer;
        this.processedMessages = processedMessages;
        this.pauses = pauses;
        this.clock = clock;
        this.telemetry = telemetry;
    }

    @Override
    public void record(BusinessEcho echo) {
        Optional<Business> found = businesses.findByPhoneNumberId(echo.phoneNumberId());
        if (found.isEmpty()) {
            log.warn("Eco para un número no registrado: {}", echo.phoneNumberId());
            return;
        }
        Business business = found.get();
        ContactPseudonym contact = pseudonymizer.pseudonymOf(business.id(), echo.contact());
        String ref = pseudonymizer.messageRef(echo.messageId());
        if (processedMessages.isRegistered(ref)) {
            telemetry.record(new BusinessPause(business.id(), contact, ref, PauseKind.ECO_PROPIO, null));
            return;
        }
        Instant now = clock.instant();
        Instant base = echo.sentAt() == null || echo.sentAt().isAfter(now) ? now : echo.sentAt();
        Instant until = base.plus(business.silenceAfterBusinessReply());
        if (business.silenceAfterBusinessReply().isZero() || !until.isAfter(now)) {
            telemetry.record(new BusinessPause(business.id(), contact, ref, PauseKind.ECO_SIN_EFECTO, null));
            return;
        }
        pauses.extendPause(business.id(), contact, until);
        // Si había una pausa más larga se queda esa: el evento dice hasta cuándo no se contesta de verdad.
        Instant effective = pauses.pausedUntil(business.id(), contact).filter(u -> u.isAfter(until)).orElse(until);
        telemetry.record(new BusinessPause(business.id(), contact, ref, PauseKind.ECO_PAUSA, effective));
    }
}
