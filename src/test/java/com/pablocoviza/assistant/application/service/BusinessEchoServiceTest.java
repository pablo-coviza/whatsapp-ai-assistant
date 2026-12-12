package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PauseKind;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessEcho;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class BusinessEchoServiceTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final BusinessId ID = new BusinessId("estudio-nora");
    private static final Instant NOW = Instant.parse("2026-10-19T10:00:00Z");

    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(ID);
    private final MutableClock clock = new MutableClock(NOW, ZoneId.of("Europe/Madrid"));
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final InMemoryProcessedMessageRepository processed = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);
    private final FakeTelemetry telemetry = new FakeTelemetry();

    private BusinessEchoService service(Duration silence) {
        Business business = new Business(ID, "Estudio Nora", PHONE_NUMBER_ID, "i", "f", null, silence);
        return new BusinessEchoService(new ConfiguredBusinessRepository(List.of(business)), pseudonymizer, processed, pauses,
                clock, telemetry);
    }

    private ContactPseudonym contact() {
        return pseudonymizer.pseudonymOf(ID, CONTACT);
    }

    private static BusinessEcho echo(String id, Instant sentAt) {
        return new BusinessEcho(id, PHONE_NUMBER_ID, CONTACT, sentAt);
    }

    @Test
    void unEcoPausaDoceHorasPorDefectoDesdeSuTimestamp() {
        service(null).record(echo("wamid.eco1", NOW.minusSeconds(30)));

        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.minusSeconds(30).plus(Duration.ofHours(12)));
        assertThat(telemetry.of(BusinessPause.class)).singleElement().satisfies(pause -> {
            assertThat(pause.kind()).isEqualTo(PauseKind.ECO_PAUSA);
            assertThat(pause.business()).isEqualTo(ID);
            assertThat(pause.contact()).isEqualTo(contact());
            assertThat(pause.messageRef()).isEqualTo(pseudonymizer.messageRef("wamid.eco1"));
            assertThat(pause.until()).isEqualTo(NOW.minusSeconds(30).plus(Duration.ofHours(12)));
        });
    }

    @Test
    void laVentanaEsLaDeCadaNegocio() {
        service(Duration.ofHours(2)).record(echo("wamid.eco1", NOW));

        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(2)));
    }

    @Test
    void conSilencioACeroNoPausaNada() {
        service(Duration.ZERO).record(echo("wamid.eco1", NOW));

        assertThat(pauses.pausedUntil(ID, contact())).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).singleElement().extracting(BusinessPause::kind)
                .isEqualTo(PauseKind.ECO_SIN_EFECTO);
    }

    @Test
    void unEcoAntiguoQueMetaReenviaTardeYaNoPausa() {
        service(Duration.ofHours(12)).record(echo("wamid.eco1", NOW.minus(Duration.ofHours(13))));

        assertThat(pauses.pausedUntil(ID, contact())).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).singleElement().extracting(BusinessPause::kind)
                .isEqualTo(PauseKind.ECO_SIN_EFECTO);
    }

    @Test
    void unTimestampDelFuturoNoAlargaLaPausaMasDeLaVentana() {
        service(Duration.ofHours(12)).record(echo("wamid.eco1", NOW.plus(Duration.ofDays(30))));

        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(12)));
    }

    @Test
    void sinTimestampLegibleCuentaDesdeAhora() {
        service(Duration.ofHours(12)).record(echo("wamid.eco1", null));

        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(12)));
    }

    @Test
    void elMismoEcoReenviadoDaLaMismaPausa() {
        BusinessEchoService service = service(Duration.ofHours(12));

        service.record(echo("wamid.eco1", NOW));
        service.record(echo("wamid.eco1", NOW));

        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(12)));
    }

    @Test
    void otroMensajeDelNegocioAlargaLaPausaYUnoViejoNoLaAcorta() {
        BusinessEchoService service = service(Duration.ofHours(12));
        service.record(echo("wamid.eco1", NOW));

        clock.advance(Duration.ofHours(5));
        service.record(echo("wamid.eco2", clock.instant()));
        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(17)));

        // El primero, reenviado por Meta con retraso: la pausa se queda en las 17 h.
        service.record(echo("wamid.eco1", NOW));
        assertThat(pauses.pausedUntil(ID, contact())).contains(NOW.plus(Duration.ofHours(17)));
        assertThat(telemetry.of(BusinessPause.class)).last().satisfies(pause -> {
            assertThat(pause.kind()).isEqualTo(PauseKind.ECO_PAUSA);
            assertThat(pause.until()).as("el evento dice hasta cuándo no se contesta de verdad")
                    .isEqualTo(NOW.plus(Duration.ofHours(17)));
        });
    }

    /** Meta no manda eco de lo que envía la API; si algún día lo hiciera, el wamid del asistente no pausa. */
    @Test
    void elEcoDeUnMensajeQueEnvioElPropioAsistenteNoPausa() {
        processed.registerIfNew(pseudonymizer.messageRef("wamid.del.asistente"), NOW);

        service(Duration.ofHours(12)).record(echo("wamid.del.asistente", NOW));

        assertThat(pauses.pausedUntil(ID, contact())).isEmpty();
        assertThat(telemetry.of(BusinessPause.class)).singleElement().extracting(BusinessPause::kind)
                .isEqualTo(PauseKind.ECO_PROPIO);
    }

    @Test
    void unEcoDeUnNumeroNoRegistradoSeIgnoraSinEventos() {
        service(Duration.ofHours(12)).record(new BusinessEcho("wamid.eco1", "999", CONTACT, NOW));

        assertThat(pauses.pausedUntil(ID, contact())).isEmpty();
        assertThat(telemetry.events()).isEmpty();
    }

    /** El teléfono del eco (to) y el del mensaje entrante (from) dan el mismo seudónimo: si no, la pausa no se aplicaría. */
    @Test
    void laPausaSeGuardaConElMismoSeudonimoQueUsaElMensajeEntrante() {
        service(Duration.ofHours(12)).record(echo("wamid.eco1", NOW));

        assertThat(telemetry.of(BusinessPause.class).getFirst().contact())
                .isEqualTo(pseudonymizer.pseudonymOf(ID, new ContactId("34600000001")));
        assertThat(pauses.pausedUntil(ID, pseudonymizer.pseudonymOf(ID, new ContactId("34600000001")))).isPresent();
    }
}
