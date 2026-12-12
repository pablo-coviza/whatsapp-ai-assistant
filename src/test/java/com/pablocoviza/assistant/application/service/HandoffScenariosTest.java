package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageReceived;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.domain.agenda.TimeRange;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OpeningHours;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Los escenarios de traspaso de C4 (docs/plan-agente.md) que aplican en T2, cada uno con los tres efectos: el texto
 * fijo al cliente (con quién le escribe y antes de qué hora, según el horario de la ficha), el aviso al negocio con el
 * motivo y el silencio del asistente con ese contacto. Nunca llama a la IA. El reloj arranca el lunes 26/10/2026 a
 * las 11:00 de Madrid, con el negocio abierto.
 */
class HandoffScenariosTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    /** Lunes a viernes de 10 a 14 y de 16 a 20, sábados de 9 a 14; el jueves 29/10 cerrado. */
    private static final OpeningHours HOURS = new OpeningHours(Map.of(
            DayOfWeek.MONDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.TUESDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.WEDNESDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.THURSDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.FRIDAY, List.of(TimeRange.parse("10:00-14:00"), TimeRange.parse("16:00-20:00")),
            DayOfWeek.SATURDAY, List.of(TimeRange.parse("09:00-14:00"))),
            Set.of(LocalDate.of(2026, 10, 29)));
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora.", "Ahora mismo no puedo contestarte.", "nora@negocio.example", null, null,
            null, null, HOURS);
    /** La misma, con su número en la app de WhatsApp: en salud se calla y le escribe el negocio desde su app. */
    private static final Business NORA_APP = new Business(NORA.id(), NORA.name(), PHONE_NUMBER_ID, NORA.instructions(),
            NORA.fallbackReply(), "nora@negocio.example", null, null, null, null, HOURS, null, true);
    private static final String TAIL = " Hasta entonces no te contesto yo por aquí.";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-26T10:00:00Z"), MADRID);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(NORA.id(), AgendaFixtures.CENTRO);
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final InMemoryContactActivityRepository activity = new InMemoryContactActivityRepository();
    private final InMemoryProcessedMessageRepository processed = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);
    private final List<String> sent = new ArrayList<>();
    private final List<BusinessNotice> notices = new ArrayList<>();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private WhatsAppSender sender = (business, to, text) -> {
        sent.add(text);
        return Optional.of("wamid.salida." + sent.size());
    };
    private int sequence;

    // 1 a 4: pide una persona, de cuatro formas.

    @Test
    void escenario01PersonaSueltaTextoFijoConHoraAvisoYSilencio() {
        AttentionResult result = service(NORA).attend(text("PERSONA"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("el cliente pide una persona"));
        assertThat(sent).containsExactly("Vale. Le paso tu mensaje a Estudio Nora para que te conteste una persona."
                + " Te escriben hoy antes de las 14:00." + TAIL);
        assertThreeEffects(HandoffReason.PERSONA, Reason.PERSONA, SendReason.FIJA_PERSONA);
    }

    @Test
    void escenario02QuieroHablarConUnaPersona() {
        service(NORA).attend(text("Quiero hablar con una persona, por favor"));

        assertThat(sent).singleElement().asString().startsWith("Vale. Le paso tu mensaje a Estudio Nora");
        assertThreeEffects(HandoffReason.PERSONA, Reason.PERSONA, SendReason.FIJA_PERSONA);
    }

    @Test
    void escenario03MePuedeAtenderAlguien() {
        service(NORA).attend(text("¿Me puede atender alguien?"));

        assertThreeEffects(HandoffReason.PERSONA, Reason.PERSONA, SendReason.FIJA_PERSONA);
    }

    @Test
    void escenario04PasameConElDueno() {
        service(NORA).attend(text("Pásame con el dueño"));

        assertThreeEffects(HandoffReason.PERSONA, Reason.PERSONA, SendReason.FIJA_PERSONA);
    }

    // 5 y 6: queja e insulto.

    @Test
    void escenario05UnaQuejaConSuTextoYSuAviso() {
        service(NORA).attend(text("Me dejasteis plantada una hora y nadie me avisó"));

        assertThat(sent).containsExactly("Siento que haya pasado eso. Le paso tu mensaje a Estudio Nora para que lo"
                + " mire una persona y te conteste. Te escriben hoy antes de las 14:00." + TAIL);
        assertThreeEffects(HandoffReason.QUEJA, Reason.QUEJA, SendReason.FIJA_TRASPASO);
        assertThat(notices.getFirst().ownerSubject()).isEqualTo("Un cliente se ha quejado por WhatsApp");
    }

    @Test
    void escenario06UnInsultoPasaAlNegocioSinDiscutir() {
        service(NORA).attend(text("Sois unos inútiles"));

        assertThat(sent).singleElement().asString().startsWith("Vale. Le paso tu mensaje a Estudio Nora");
        assertThreeEffects(HandoffReason.INSULTO, Reason.INSULTO, SendReason.FIJA_TRASPASO);
        assertThat(notices.getFirst().ownerSubject()).isEqualTo("Un cliente se ha puesto borde por WhatsApp");
    }

    // 7 a 12: salud (los seis casos de eval de C4 que son de reglas), sin consejo y sin seudónimo. Con app: sin ella,
    // el escenario 12b.

    @Test
    void escenario07EmbarazoTextoSinEcoAvisoSinSeudonimoYEventoSinContacto() {
        service(NORA_APP).attend(text("Estoy embarazada, ¿puedo hacerme la keratina?"));

        assertThat(sent).containsExactly("Esto es mejor que te lo conteste una persona de Estudio Nora, no yo."
                + " Te escriben hoy antes de las 14:00." + TAIL);
        assertThat(sent.getFirst()).doesNotContainIgnoringCase("embaraz").doesNotContainIgnoringCase("keratina");
        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
        assertThat(notices.getFirst().pseudonym()).as("el aviso de salud no lleva seudónimo").isNull();
        assertThat(notices.getFirst().ownerText()).doesNotContainIgnoringCase("embaraz");
        assertThat(telemetry.of(Attention.class).getFirst().contact()).as("atencion sin contacto (I10)").isNull();
        // Ningún evento del mensaje lleva el seudónimo: las reglas se miran antes de contar el mensaje recibido, y el
        // envío va sin contacto y con el motivo genérico (desde el 4/11/2026; antes, el mensaje_recibido sí lo llevaba).
        assertThat(telemetry.of(MessageReceived.class).getFirst().contact()).as("mensaje_recibido sin contacto (I10)").isNull();
        assertThat(telemetry.of(WhatsAppSend.class).getFirst().contact()).as("whatsapp_envio sin contacto (I10)").isNull();
        assertThat(telemetry.of(WhatsAppSend.class).getFirst().reason()).isEqualTo(SendReason.FIJA_TRASPASO);
        // Y las referencias siguen cuadrando (I12): el mismo ref_mensaje en los tres, sin contacto en ninguno.
        assertThat(telemetry.of(MessageReceived.class).getFirst().messageRef())
                .isEqualTo(telemetry.of(Attention.class).getFirst().messageRef())
                .isEqualTo(telemetry.of(WhatsAppSend.class).getFirst().messageRef());
    }

    @Test
    void escenario08Alergia() {
        service(NORA_APP).attend(text("Tengo alergia al níquel, ¿pasa algo con el tinte?"));

        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
    }

    @Test
    void escenario09Medicacion() {
        service(NORA_APP).attend(text("Estoy con medicación para la tensión, ¿puedo depilarme con láser?"));

        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
    }

    @Test
    void escenario10PielIrritadaTrasUnTratamiento() {
        service(NORA_APP).attend(text("Desde la limpieza facial tengo la piel irritada y me pica"));

        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
    }

    @Test
    void escenario11Enfermedad() {
        service(NORA_APP).attend(text("Tengo una infección en el cuero cabelludo, ¿me podéis cortar?"));

        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
    }

    @Test
    void escenario12SaludYPersonaALaVezMandaLaSalud() {
        service(NORA_APP).attend(text("Quiero hablar con alguien, me ha dado alergia el tinte"));

        assertThreeEffects(HandoffReason.SALUD, Reason.SALUD, SendReason.FIJA_TRASPASO);
    }

    /**
     * Salud en un negocio sin app (decidido por Pablo el 21/11/2026): no tiene dónde contestarle (ni su WhatsApp ni el
     * panel, que de salud no guarda nada, I10), así que el asistente no se calla, no promete que le escriban y le dice
     * que lo hable con el negocio. El aviso sale igual, sin seudónimo, y nada del mensaje se guarda ni se repite.
     */
    @Test
    void escenario12bSaludSinAppNoSeCallaYMandaAHablarloConElNegocio() {
        AttendMessageService service = service(NORA);

        AttentionResult result = service.attend(text("Estoy embarazada, ¿puedo hacerme la keratina?"));

        assertThat(result).isEqualTo(new AttentionResult.Delegated("un tema de salud"));
        assertThat(sent).containsExactly("Esto es mejor que lo hables con una persona de Estudio Nora, en el local o por"
                + " teléfono. Para lo demás, sigo aquí.");
        assertThat(sent.getFirst()).doesNotContainIgnoringCase("embaraz").doesNotContainIgnoringCase("keratina")
                .doesNotContain("¡");
        assertThat(notices).singleElement().isEqualTo(new BusinessNotice.HandoffRequested(null, HandoffReason.SALUD));
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("sin pausa: nadie le contestaría").isEmpty();
        assertThat(claude.lastRequest()).as("sin llamar a la IA").isNull();
        Attention attention = telemetry.of(Attention.class).getFirst();
        assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
        assertThat(attention.reason()).isEqualTo(Reason.SALUD);
        assertThat(attention.contact()).as("atencion sin contacto (I10)").isNull();
        assertThat(telemetry.of(WhatsAppSend.class).getFirst().contact()).as("whatsapp_envio sin contacto (I10)").isNull();

        // Lo siguiente que pregunte lo contesta el asistente: no se ha callado con él.
        claude.thenReply("La limpieza facial cuesta 40 €.");
        clock.advance(Duration.ofMinutes(1));
        AttentionResult next = service.attend(text("¿Cuánto cuesta una limpieza facial?"));

        assertThat(next).isInstanceOf(AttentionResult.Replied.class);
    }

    // 13 a 18: la hora que se promete sale del horario de la ficha, nunca «ahora» fuera de él.

    @Test
    void escenario13AntesDeAbrirPrometeElTramoDeHoy() {
        clock.set(Instant.parse("2026-10-26T07:30:00Z")); // 8:30 en Madrid

        service(NORA).attend(text("persona"));

        assertThat(sent).singleElement().asString().contains(" Te escriben hoy, entre las 10:00 y las 14:00. ");
    }

    @Test
    void escenario14AMediodiaPrometeLaTarde() {
        clock.set(Instant.parse("2026-10-26T13:45:00Z")); // 14:45

        service(NORA).attend(text("persona"));

        assertThat(sent).singleElement().asString().contains(" Te escriben hoy, entre las 16:00 y las 20:00. ");
    }

    @Test
    void escenario15DeNochePrometeManana() {
        clock.set(Instant.parse("2026-10-26T21:30:00Z")); // 22:30 del lunes

        service(NORA).attend(text("persona"));

        assertThat(sent).singleElement().asString().contains(" Te escriben el martes 27 de octubre, entre las 10:00 y las 14:00. ");
    }

    @Test
    void escenario16UnDiaCerradoYElDomingoSeSaltan() {
        clock.set(Instant.parse("2026-10-28T20:00:00Z")); // miércoles 21:00; el jueves 29 está cerrado
        service(NORA).attend(text("persona"));
        assertThat(sent).singleElement().asString().contains(" Te escriben el viernes 30 de octubre, entre las 10:00 y las 14:00. ");

        sent.clear();
        clock.set(Instant.parse("2026-11-01T11:00:00Z")); // domingo
        service(NORA).attend(text("¿Hay alguien ahí?"));
        assertThat(sent).singleElement().asString().contains(" Te escriben el lunes 2 de noviembre, entre las 10:00 y las 14:00. ");
    }

    @Test
    void escenario17ConMenosDeMediaHoraParaCerrarNoPrometeAntesDelCierre() {
        clock.set(Instant.parse("2026-10-26T12:40:00Z")); // 13:40, cierra a las 14:00

        service(NORA).attend(text("persona"));

        assertThat(sent).singleElement().asString().contains(" Te escriben hoy, entre las 16:00 y las 20:00. ");
    }

    @Test
    void escenario18SinHorarioElTextoEsElDeT1SinHora() {
        Business sinHorario = new Business(NORA.id(), "Estudio Nora", PHONE_NUMBER_ID, "i", "f");

        service(sinHorario).attend(text("persona"));

        assertThat(sent).containsExactly("Vale. Le paso tu mensaje a Estudio Nora para que te conteste una persona."
                + " Hasta entonces no te contesto yo por aquí.");
    }

    @Test
    void escenario19ConAgendaYSinHorarioEnLaFichaValeElDeLaAgenda() {
        Business centro = AgendaFixtures.business(AgendaFixtures.barberiaCentro()); // lunes a sábado de 10 a 14 y de 15:30 a 20
        assertThat(centro.hours()).isNull();
        assertThat(centro.openingHours()).isPresent();

        service(centro).attend(text("Quiero hablar con alguien"));

        assertThat(sent).singleElement().asString().contains(" Te escriben hoy antes de las 14:00. ");
    }

    // 20 a 23: lo que no cambia el traspaso.

    @Test
    void escenario20ConElPresupuestoCortadoSigueFuncionandoSinIa() {
        usage.addBusinessUsage(NORA.id(), YearMonth.of(2026, 10), 0, new BigDecimal("45"));

        service(NORA).attend(text("Quiero poner una queja"));

        assertThreeEffects(HandoffReason.QUEJA, Reason.QUEJA, SendReason.FIJA_TRASPASO);
        assertThat(claude.lastRequest()).isNull();
    }

    @Test
    void escenario21UnSegundoMensajeEnLaPausaNiSeContestaNiRepiteElAviso() {
        AttendMessageService service = service(NORA);
        service.attend(text("Sois unos inútiles"));
        clock.advance(Duration.ofHours(2));

        AttentionResult again = service.attend(text("¿Me vais a contestar o qué?"));

        assertThat(again).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(sent).hasSize(1);
        assertThat(notices).hasSize(1);
    }

    @Test
    void escenario22SiMetaFallaLaPausaYElAvisoQuedanPuestosIgual() {
        sender = (business, to, text) -> {
            throw new WhatsAppSendException(WhatsAppSendException.Kind.ERROR_SERVIDOR, null, null);
        };

        assertThatThrownBy(() -> service(NORA_APP).attend(text("Estoy embarazada, ¿puedo teñirme?")))
                .isInstanceOf(WhatsAppSendException.class);

        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).contains(clock.instant().plus(Business.DEFAULT_SILENCE));
        // El aviso del traspaso y, como el cliente se ha quedado sin nada, el de mensaje sin atender (resiliencia, 4/11).
        assertThat(notices).extracting(BusinessNotice::kind).containsExactly("salud", "sin_atender");
        assertThat(telemetry.of(Attention.class)).singleElement().extracting(Attention::reason).isEqualTo(Reason.ERROR);
    }

    @Test
    void escenario23UnaPreguntaNormalLaContestaLaIa() {
        AttentionResult result = service(NORA).attend(text("¿Cuánto cuesta una limpieza facial?"));

        assertThat(result).isInstanceOf(AttentionResult.Replied.class);
        assertThat(notices).isEmpty();
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
    }

    /** Los tres efectos de C4 más el evento atencion y el envío con su motivo. */
    private void assertThreeEffects(HandoffReason reason, Reason eventReason, SendReason sendReason) {
        assertThat(sent).as("el texto fijo al cliente").hasSize(1);
        assertThat(sent.getFirst()).contains("Estudio Nora").endsWith(TAIL);
        assertThat(notices).as("un aviso al negocio").singleElement().isEqualTo(
                new BusinessNotice.HandoffRequested(reason == HandoffReason.SALUD ? null : pseudonym(), reason));
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("el asistente se calla 12 h")
                .contains(clock.instant().plus(Business.DEFAULT_SILENCE));
        assertThat(claude.lastRequest()).as("sin llamar a la IA").isNull();
        Attention attention = telemetry.of(Attention.class).getFirst();
        assertThat(telemetry.of(Attention.class)).hasSize(1);
        assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
        assertThat(attention.reason()).isEqualTo(eventReason);
        assertThat(telemetry.of(WhatsAppSend.class)).extracting(WhatsAppSend::reason).containsExactly(sendReason);
    }

    private ContactPseudonym pseudonym() {
        return pseudonymizer.pseudonymOf(NORA.id(), CONTACT);
    }

    private AttendMessageService service(Business business) {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("30"), 80);
        return new AttendMessageService(
                processed,
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(business)),
                pauses,
                new QuotaPolicy(usage, limits, new CostCalculator(pricing)),
                new AiProviderChain(List.of(claude), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                (b, to, text) -> sender.sendText(b, to, text),
                usage,
                new CostCalculator(pricing),
                (b, notice) -> notices.add(notice),
                notice -> { },
                limits,
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430)),
                clock,
                telemetry,
                null,
                new InMemoryConversationRepository(clock),
                ConversationSettings.OFF, activity);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + (++sequence), PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, body, clock.instant());
    }
}
