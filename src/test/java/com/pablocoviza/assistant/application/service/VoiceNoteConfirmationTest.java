package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.WhatsAppSendException;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.booking.BookingService;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.domain.agenda.AgendaCustomer;
import com.pablocoviza.assistant.domain.agenda.Appointment;
import com.pablocoviza.assistant.domain.agenda.Interval;
import com.pablocoviza.assistant.domain.agenda.ReminderSettings;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import com.pablocoviza.assistant.domain.model.Excerpt;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.OutgoingMessage;
import com.pablocoviza.assistant.domain.model.ReminderConsent;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryAgenda;
import com.pablocoviza.assistant.driven.memory.InMemoryConsentRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactActivityRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryContactPauseRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryConversationRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProcessedMessageRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryProposalRepository;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.AgendaFixtures;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeMediaDownloader;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestControls;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import com.pablocoviza.assistant.support.TestVoice;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Lo que no puede hacer una nota de voz sin confirmación, y la repregunta (docs/voz/03-diseno.md, 3.8): desde un audio
 * nada se reserva, se cambia ni se cancela sin pulsar el botón, «baja» no retira el permiso de los recordatorios, y un
 * audio que no se entiende recibe una pregunta antes de callar al asistente.
 */
class VoiceNoteConfirmationTest {

    private static final String PHONE_NUMBER_ID = "1234567890";
    private static final ContactId CONTACT = new ContactId("34600000001");
    private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");
    private static final YearMonth MONTH = YearMonth.of(2026, 11);
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", PHONE_NUMBER_ID,
            "Eres el asistente de Estudio Nora.", "Ahora mismo no puedo contestarte.", "nora@negocio.example", null,
            AgendaFixtures.barberiaCentro().withReminders(new ReminderSettings("recordatorio_cita_v1", null)));
    private static final MediaRef OGG = new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true);
    private static final VoiceSettings.Texts TEXTS = VoiceSettings.Texts.DEFAULT;
    private static final String UNKNOWN_REPLY = "No lo sé seguro. Se lo paso a Estudio Nora y te contestan.";

    /** Jueves 12/11/2026 a las 11:00 en Madrid: «mañana a las 18:00» es el viernes 13, libre en la agenda vacía. */
    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-12T10:00:00Z"), MADRID);
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer(NORA.id());
    private final FlakyUsage usage = new FlakyUsage();
    private final InMemoryContactPauseRepository pauses = new InMemoryContactPauseRepository();
    private final InMemoryConversationRepository conversations = new InMemoryConversationRepository(clock);
    private final InMemoryProcessedMessageRepository processed = new InMemoryProcessedMessageRepository(Duration.ofDays(8), clock);
    private final InMemoryConsentRepository consents = new InMemoryConsentRepository();
    private final CountingAgenda agenda = new CountingAgenda();
    private final List<OutgoingMessage> sent = Collections.synchronizedList(new ArrayList<>());
    private final List<BusinessNotice> notices = Collections.synchronizedList(new ArrayList<>());
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final FakeMediaDownloader downloader = new FakeMediaDownloader();
    private final FakeTranscription transcription = new FakeTranscription();
    private final AtomicInteger sequence = new AtomicInteger();
    /** La IA que contesta; los tests de varios audios a la vez ponen una que contesta según lo que le llega. */
    private AiProvider ai = claude;
    private boolean sendFails;
    /** El aviso de IA que lleva la primera respuesta a un contacto; null, sin aviso. */
    private String aiNotice;

    // Reservar, cambiar y cancelar: el único efecto sobre la agenda es el botón de confirmar.

    @Test
    void reservarDesdeUnAudioSoloProponeYElBotonEsElQueReserva() {
        AttendMessageService service = service();
        transcription.hearing("Hola, ¿tenéis hueco mañana a las 18:00 para corte y barba?");

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.BookingReplied.class);
        OutgoingMessage.Buttons proposal = lastButtons();
        assertThat(proposal.body()).as("la propuesta repite lo entendido").contains("Corte y barba", "Viernes 13", "18:00");
        assertThat(agenda.writes()).as("sin pulsar, nada en la agenda").isZero();
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.CITA);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });

        transcription.hearing("Sí.");
        service.attend(note());
        assertThat(lastButtons().buttons()).as("un «sí» dicho vuelve a mandar los botones")
                .extracting(OutgoingMessage.Button::id).isEqualTo(proposal.buttons().stream().map(OutgoingMessage.Button::id).toList());
        assertThat(agenda.writes()).as("un «sí» transcrito no reserva").isZero();
        assertThat(upcoming()).isEmpty();

        service.attend(press(proposal.buttons().getFirst().id()));
        assertThat(agenda.writes()).isEqualTo(1);
        assertThat(upcoming()).singleElement().extracting(Appointment::service).isEqualTo("s02");
    }

    @Test
    void cancelarDesdeUnAudioSoloProponeYElBotonEsElQueCancela() {
        AttendMessageService service = service();
        String appointment = book(service);
        int before = agenda.writes();
        transcription.hearing("Cancélala, por favor.");

        service.attend(note());

        OutgoingMessage.Buttons proposal = lastButtons();
        assertThat(agenda.writes()).isEqualTo(before);
        assertThat(agenda.find(NORA.id(), appointment)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CONFIRMED);

        transcription.hearing("Sí");
        service.attend(note());
        assertThat(agenda.writes()).as("un «sí» transcrito no cancela").isEqualTo(before);
        assertThat(agenda.find(NORA.id(), appointment)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CONFIRMED);

        service.attend(press(proposal.buttons().getFirst().id()));
        assertThat(agenda.find(NORA.id(), appointment)).get().extracting(Appointment::status).isEqualTo(Appointment.Status.CANCELLED);
    }

    @Test
    void cambiarDesdeUnAudioSoloProponeYElBotonEsElQueCambia() {
        AttendMessageService service = service();
        String appointment = book(service);
        Interval original = agenda.find(NORA.id(), appointment).orElseThrow().interval();
        int before = agenda.writes();
        transcription.hearing("Mejor cámbiala al lunes a las 6.");

        service.attend(note());

        OutgoingMessage.Buttons proposal = lastButtons();
        assertThat(proposal.body()).contains("lunes 16", "18:00");
        assertThat(agenda.writes()).isEqualTo(before);

        transcription.hearing("Sí, vale");
        service.attend(note());
        assertThat(agenda.writes()).as("un «sí» transcrito no cambia").isEqualTo(before);
        assertThat(agenda.find(NORA.id(), appointment)).get().extracting(Appointment::interval).isEqualTo(original);

        service.attend(press(proposal.buttons().getFirst().id()));
        assertThat(agenda.find(NORA.id(), appointment)).get().extracting(Appointment::interval).isNotEqualTo(original);
    }

    /** «Baja» por escrito retira el permiso de los recordatorios; dicha en un audio solo explica cómo hacerlo. */
    @Test
    void bajaDichaEnUnAudioNoRetiraElPermiso() {
        ReminderConsent given = new ReminderConsent(true, "v1", clock.instant());
        consents.record(NORA.id(), pseudonym(), given);
        AttendMessageService service = service();
        transcription.hearing("Baja.");

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(texts()).containsExactly(TEXTS.audioUnsubscribe());
        assertThat(consents.consent(NORA.id(), pseudonym())).as("el permiso sigue como estaba").contains(given);
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
            assertThat(attention.reason()).isEqualTo(Reason.AUDIO_BAJA);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_AUDIO_BAJA);

        service.attend(text("BAJA"));
        assertThat(consents.consent(NORA.id(), pseudonym())).map(ReminderConsent::reminders).as("escrita, sí").contains(false);
    }

    // La repregunta: si no se entiende, se pregunta una vez; a la segunda, el camino de hoy.

    @Test
    void siLaIaNoSabeLaPrimeraVezSeLePideQueLoEscribaSinCallarAlAsistente() {
        claude.replyingWith("[NO_SE]");
        transcription.hearing("¿Hacéis el tratamiento ese del que me habló mi prima?");

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(texts()).containsExactly(TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("sin pausa").isEmpty();
        assertThat(notices).as("sin aviso al negocio").isEmpty();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.FIJA);
            assertThat(attention.reason()).isEqualTo(Reason.AUDIO_NO_SABE);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
            assertThat(attention.aiCostUsdMicros()).as("la IA se ha gastado").isPositive();
        });
        assertThat(telemetry.of(WhatsAppSend.class)).singleElement().extracting(WhatsAppSend::reason).isEqualTo(SendReason.FIJA_AUDIO_NO_SABE);
        assertThat(usage.businessUsage(NORA.id(), MONTH).aiCost()).as("y su coste entra en el mes").isPositive();
        assertThat(memory()).as("el turno de la repregunta queda en la memoria").containsExactly(
                new ConversationTurn(ConversationTurn.Speaker.CLIENTE, "¿Hacéis el tratamiento ese del que me habló mi prima?",
                        clock.instant(), true),
                new ConversationTurn(ConversationTurn.Speaker.ASISTENTE, TEXTS.audioUnclear(), clock.instant(), false));
    }

    /** El mismo «no sé» con un mensaje escrito sigue como hoy: respuesta prudente, pausa y aviso a la primera. */
    @Test
    void unTextoQueLaIaNoSabeSigueComoHoy() {
        claude.replyingWith("[NO_SE]");

        AttentionResult result = service().attend(text("¿Hacéis el tratamiento ese del que me habló mi prima?"));

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(texts()).containsExactly(UNKNOWN_REPLY);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isPresent();
        assertThat(notices).containsExactly(new BusinessNotice.QuestionPending(pseudonym()));
    }

    /**
     * Un enlace suelto (un reel compartido por error en la demo, 20/11/2026) sigue pasando al negocio como consulta, y
     * el aviso sabe que era solo un enlace: lleva un sí, nunca el enlace.
     */
    @Test
    void unEnlaceSueltoQueLaIaNoSabePasaComoConsultaYElAvisoSabeQueEraUnEnlace() {
        claude.replyingWith("[NO_SE]");

        AttentionResult result = service().attend(text("https://www.facebook.com/reel/1234567890?mibextid=abc"));

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(texts()).containsExactly(UNKNOWN_REPLY);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isPresent();
        assertThat(notices).containsExactly(new BusinessNotice.QuestionPending(pseudonym(), null, true));
        assertThat(notices.getFirst().ownerText()).contains("te ha mandado un enlace").doesNotContain("facebook", "reel");
        assertThat(notices.getFirst().toString()).as("ni en lo que se imprime").doesNotContain("facebook", "reel");
    }

    /** Con una palabra más ya es una pregunta. */
    @Test
    void unEnlaceConTextoNoEsUnEnlaceSuelto() {
        claude.replyingWith("[NO_SE]");

        service().attend(text("¿Tenéis esto? https://www.facebook.com/reel/1234567890"));

        assertThat(notices).containsExactly(new BusinessNotice.QuestionPending(pseudonym()));
    }

    /** Lo dictado en una nota de voz nunca es «un enlace suelto»: su aviso lleva el extracto, con el enlace quitado. */
    @Test
    void unEnlaceDictadoEnUnaNotaDeVozNoEsUnEnlaceSuelto() {
        claude.replyingWith("[NO_SE]");
        transcription.hearing("https://www.facebook.com/reel/1234567890");
        AttendMessageService service = service();
        service.attend(note());
        clock.advance(Duration.ofSeconds(31));

        service.attend(note());

        assertThat(notices).containsExactly(
                new BusinessNotice.QuestionPending(pseudonym(), Excerpt.of("[enlace quitado]").orElseThrow(), false));
    }

    @Test
    void elSegundoAudioQueLaIaNoSabeRecibeLaRespuestaPrudenteConSuPausa() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        service.attend(note());
        clock.advance(Duration.ofSeconds(31));

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(texts()).containsExactly(TEXTS.audioUnclear(), UNKNOWN_REPLY);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isPresent();
        assertThat(notices).as("la consulta pendiente lleva lo que dijo en la nota").containsExactly(
                new BusinessNotice.QuestionPending(pseudonym(), Excerpt.of("texto de la nota").orElseThrow()));
        assertThat(telemetry.of(Attention.class)).last().satisfies(attention -> {
            assertThat(attention.outcome()).isEqualTo(Outcome.TRASPASO);
            assertThat(attention.reason()).isEqualTo(Reason.NO_SABE);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });
    }

    /** El segundo audio sin nada que entender pasa al negocio, como quien pide una persona. */
    @Test
    void elSegundoAudioVacioPasaAlNegocio() {
        transcription.hearing("");
        AttendMessageService service = service();
        service.attend(note());
        clock.advance(Duration.ofMinutes(9));

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(texts()).hasSize(2).first().isEqualTo(TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isPresent();
        assertThat(notices).containsExactly(new BusinessNotice.HandoffRequested(pseudonym(), HandoffReason.PERSONA));
        assertThat(telemetry.of(Attention.class)).last().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.PERSONA);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });
        assertThat(claude.calls()).isZero();
    }

    /**
     * Otro trozo de la misma ráfaga (mandado antes de la pregunta, en el mismo segundo o en los 30 s siguientes) que
     * tampoco se entiende ni repite la pregunta ni cuenta como segunda: se queda sin respuesta, y lo que dijo se guarda
     * para cuando el cliente escriba.
     */
    @Test
    void unTrozoDeLaMismaRafagaQueNoSeEntiendeSeQuedaSinRespuestaYSuTextoQuedaEnLaMemoria() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        Instant asked = clock.instant();
        transcription.hearing("quería saber cuánto");
        service.attend(note());

        transcription.hearing("trozo de antes");
        assertThat(service.attend(note(asked.minusSeconds(5)))).as("mandado antes").isInstanceOf(AttentionResult.Silenced.class);
        transcription.hearing("trozo del mismo segundo");
        assertThat(service.attend(note(asked))).as("en el mismo segundo").isInstanceOf(AttentionResult.Silenced.class);
        clock.advance(Duration.ofSeconds(40));
        transcription.hearing("trozo de los 30 segundos");
        assertThat(service.attend(note(asked.plusSeconds(29)))).as("29 s después").isInstanceOf(AttentionResult.Silenced.class);
        transcription.hearing("");
        assertThat(service.attend(note(asked.plusSeconds(10)))).as("y uno vacío").isInstanceOf(AttentionResult.Silenced.class);

        assertThat(texts()).as("una sola pregunta").containsExactly(TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
        assertThat(notices).isEmpty();
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).containsExactly(Reason.AUDIO_NO_SABE,
                Reason.AUDIO_REPETIDO, Reason.AUDIO_REPETIDO, Reason.AUDIO_REPETIDO, Reason.AUDIO_REPETIDO);
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::outcome).isEqualTo(Outcome.SILENCIADO);
        assertThat(memory()).extracting(ConversationTurn::text).containsExactly("quería saber cuánto", TEXTS.audioUnclear(),
                "trozo de antes", "trozo del mismo segundo", "trozo de los 30 segundos");
        assertThat(memory()).filteredOn(turn -> turn.speaker() == ConversationTurn.Speaker.CLIENTE).allMatch(ConversationTurn::voice);
        assertThat(usage.businessUsage(NORA.id(), MONTH).replies()).as("lo que no se envía no cuenta como respuesta").isEqualTo(1);
    }

    /** Pasados 10 minutos de la pregunta, un audio que no se entiende vuelve a ser el primero. */
    @Test
    void pasados10MinutosVuelveASerLaPrimera() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        service.attend(note());
        clock.advance(Duration.ofMinutes(11));

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(texts()).containsExactly(TEXTS.audioUnclear(), TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
    }

    /** Si la pregunta no llega a salir, no cuenta: el siguiente audio que no se entienda vuelve a preguntar. */
    @Test
    void siElEnvioDeLaPreguntaFallaLaMarcaSeBorra() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        sendFails = true;
        assertThatThrownBy(() -> service.attend(note())).isInstanceOf(WhatsAppSendException.class);
        sendFails = false;
        clock.advance(Duration.ofSeconds(45));

        AttentionResult result = service.attend(note());

        assertThat(result).as("es la primera otra vez").isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(texts()).containsExactly(TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
    }

    /** Dos trozos de una ráfaga que no se entienden y se atienden a la vez: una sola pregunta y ningún silencio. */
    @Test
    void dosTrozosALaVezQueNoSeEntiendenRecibenUnaSolaPreguntaYNingunSilencio() throws Exception {
        ai = answering(prompt -> "[NO_SE]");
        CyclicBarrier together = new CyclicBarrier(2);
        transcription.whileTranscribing(() -> await(together));
        AttendMessageService service = service();

        List<AttentionResult> results = atOnce(() -> service.attend(note()), () -> service.attend(note()));

        assertThat(results).hasSize(2);
        assertThat(texts()).containsExactly(TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("ningún silencio de 12 h").isEmpty();
        assertThat(notices).isEmpty();
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason)
                .containsExactlyInAnyOrder(Reason.AUDIO_NO_SABE, Reason.AUDIO_REPETIDO);
    }

    /** Tres audios seguidos a la vez, y la IA no sabe qué hacer con dos: el que se entiende se contesta y nadie calla. */
    @Test
    void tresAudiosALaVezConDosQueLaIaNoSabeNoCallanAlAsistente() throws Exception {
        ai = answering(prompt -> prompt.contains("cuánto cuesta el corte") ? "El corte son 15 €." : "[NO_SE]");
        CyclicBarrier together = new CyclicBarrier(3);
        transcription.thenHear("Hola, buenas").thenHear("quería saber cuánto cuesta el corte").thenHear("el de caballero");
        transcription.whileTranscribing(() -> await(together));
        AttendMessageService service = service();

        atOnce(() -> service.attend(note()), () -> service.attend(note()), () -> service.attend(note()));

        assertThat(texts()).containsExactlyInAnyOrder("El corte son 15 €.", TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("ningún silencio de 12 h").isEmpty();
        assertThat(notices).isEmpty();
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason)
                .containsExactlyInAnyOrder(Reason.IA, Reason.AUDIO_NO_SABE, Reason.AUDIO_REPETIDO);
    }

    /** El validador de la respuesta no cambia con un audio: si para dos respuestas, sale la prudente con su pausa. */
    @Test
    void elValidadorSigueComoHoyConUnAudio() {
        claude.thenReply("Llámanos al 600 11 22 33.").thenReply("Mi móvil es 600112233, escríbeme.");

        AttentionResult result = service().attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(texts()).containsExactly(UNKNOWN_REPLY);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isPresent();
        assertThat(telemetry.of(Attention.class)).singleElement().satisfies(attention -> {
            assertThat(attention.reason()).isEqualTo(Reason.VALIDADOR);
            assertThat(attention.origin()).isEqualTo(Origin.AUDIO);
        });
    }

    // Lo que encontró la revisión independiente de la pieza 7 (12/11/2026).

    /**
     * Los 30 s no bastan para una nota larga: una de 45 s mandada 40 s después de la pregunta ya se estaba grabando
     * cuando llegó. Solo cuenta como segunda una nota que se empezó a grabar después de la pregunta.
     */
    @Test
    void unaNotaQueYaSeEstabaGrabandoCuandoLlegoLaPreguntaNoCuentaComoSegunda() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        Instant asked = clock.instant();
        service.attend(note());
        clock.advance(Duration.ofSeconds(50));
        downloader.note(Duration.ofSeconds(45));

        AttentionResult result = service.attend(note(asked.plusSeconds(40)));

        assertThat(result).isInstanceOf(AttentionResult.Silenced.class);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).as("ningún silencio de 12 h").isEmpty();
        assertThat(texts()).containsExactly(TEXTS.audioUnclear());

        clock.advance(Duration.ofSeconds(60));
        downloader.note(Duration.ofSeconds(5));
        assertThat(service.attend(note())).as("una grabada después sí es la segunda").isInstanceOf(AttentionResult.Delegated.class);
    }

    /** Justo a los 30 s de la pregunta ya cuenta como segunda. */
    @Test
    void unaNotaCortaMandadaJustoALos30SegundosCuentaComoSegunda() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        Instant asked = clock.instant();
        service.attend(note());
        clock.advance(Duration.ofSeconds(36));
        downloader.note(Duration.ofSeconds(4));

        assertThat(service.attend(note(asked.plusSeconds(30)))).isInstanceOf(AttentionResult.Delegated.class);
    }

    /** La IA se ha gastado aunque el trozo se quede sin respuesta o el envío de la pregunta falle: entra en el mes. */
    @Test
    void elCosteDeLaIaEntraEnElMesAunqueNoSeEnvieNada() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        service.attend(note());
        BigDecimal afterQuestion = usage.businessUsage(NORA.id(), MONTH).aiCost();
        assertThat(afterQuestion).isPositive();

        service.attend(note());

        BigDecimal afterSilent = usage.businessUsage(NORA.id(), MONTH).aiCost();
        assertThat(afterSilent).as("el trozo callado").isEqualByComparingTo(afterQuestion.multiply(BigDecimal.valueOf(2)));
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::aiCostUsdMicros).asInstanceOf(
                org.assertj.core.api.InstanceOfAssertFactories.BIG_DECIMAL).isPositive();

        clock.advance(Duration.ofMinutes(11));
        sendFails = true;
        assertThatThrownBy(() -> service.attend(note())).isInstanceOf(WhatsAppSendException.class);
        assertThat(usage.businessUsage(NORA.id(), MONTH).aiCost()).as("el envío fallido")
                .isEqualByComparingTo(afterQuestion.multiply(BigDecimal.valueOf(3)));
    }

    /** Si el almacén no responde al apuntar la pregunta, se pregunta igual: mejor repetirla que callar. */
    @Test
    void siElAlmacenNoRespondeAlApuntarLaPreguntaSePreguntaIgual() {
        claude.replyingWith("[NO_SE]");
        usage.failStamps = true;
        AttendMessageService service = service();

        assertThat(service.attend(note())).isInstanceOf(AttentionResult.CannedReplied.class);
        clock.advance(Duration.ofSeconds(45));
        assertThat(service.attend(note())).isInstanceOf(AttentionResult.CannedReplied.class);

        assertThat(texts()).containsExactly(TEXTS.audioUnclear(), TEXTS.audioUnclear());
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
    }

    /** Si falla el envío y además no se puede borrar la marca, el error que sale es el del envío. */
    @Test
    void unFalloAlBorrarLaMarcaNoTapaElErrorDelEnvio() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        sendFails = true;
        usage.failUnmark = true;

        assertThatThrownBy(() -> service.attend(note())).isInstanceOf(WhatsAppSendException.class);
    }

    /** Si el almacén falla al apuntar (pudo llegar a escribir) y el envío falla, la marca se intenta borrar igual. */
    @Test
    void siElAlmacenFallaTrasEscribirYElEnvioFallaLaMarcaNoSeQueda() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        usage.stampThenFail = true;
        sendFails = true;
        assertThatThrownBy(() -> service.attend(note())).isInstanceOf(WhatsAppSendException.class);
        usage.stampThenFail = false;
        sendFails = false;
        clock.advance(Duration.ofSeconds(45));

        assertThat(service.attend(note())).as("vuelve a ser la primera").isInstanceOf(AttentionResult.CannedReplied.class);
        assertThat(pauses.pausedUntil(NORA.id(), pseudonym())).isEmpty();
    }

    /** La pregunta es lo primero que recibe ese contacto: lleva el aviso de IA, como cualquier primera respuesta. */
    @Test
    void laPreguntaLlevaElAvisoDeIaSiEsLoPrimeroQueRecibeElContacto() {
        aiNotice = "Soy el asistente virtual de {negocio}.";
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();

        service.attend(note());
        clock.advance(Duration.ofMinutes(11));
        service.attend(note());

        assertThat(texts()).containsExactly("Soy el asistente virtual de Estudio Nora.\n\n" + TEXTS.audioUnclear(),
                TEXTS.audioUnclear());
        assertThat(telemetry.of(Attention.class)).first().extracting(Attention::aiNotice).isEqualTo(true);
        assertThat(memory()).filteredOn(turn -> turn.speaker() == ConversationTurn.Speaker.ASISTENTE)
                .extracting(ConversationTurn::text).as("en la memoria, la pregunta sin el aviso").containsOnly(TEXTS.audioUnclear());
    }

    /** Vacía la primera y «no sé» la segunda, o al revés: la segunda sigue su camino de hoy. */
    @Test
    void laPrimeraVaciaYLaSegundaConLaIaSinSaberAcabaEnLaRespuestaPrudente() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        transcription.hearing("");
        service.attend(note());
        clock.advance(Duration.ofSeconds(60));
        transcription.hearing("eso que te dije");

        assertThat(service.attend(note())).isInstanceOf(AttentionResult.Delegated.class);

        assertThat(texts()).containsExactly(TEXTS.audioUnclear(), UNKNOWN_REPLY);
        assertThat(telemetry.of(Attention.class)).extracting(Attention::reason).containsExactly(Reason.AUDIO_VACIO, Reason.NO_SABE);
    }

    /**
     * Un trozo que habla de salud, después de la pregunta: pasa al negocio sin dejar el seudónimo en ningún evento del
     * mensaje ni añadir nada a la memoria (I10), haya o no una repregunta pendiente.
     */
    @Test
    void unTrozoDeSaludTrasLaPreguntaNoDejaNadaEnLaMemoria() {
        claude.replyingWith("[NO_SE]");
        AttendMessageService service = service();
        transcription.hearing("quería preguntarte una cosa");
        service.attend(note());
        List<ConversationTurn> before = memory();
        int events = telemetry.events().size();
        transcription.hearing("es que estoy embarazada y no sé si puedo teñirme");

        AttentionResult result = service.attend(note());

        assertThat(result).isInstanceOf(AttentionResult.Delegated.class);
        assertThat(memory()).as("nada nuevo en la memoria").isEqualTo(before);
        assertThat(telemetry.events().subList(events, telemetry.events().size())).as("ningún evento del mensaje con el seudónimo")
                .noneMatch(event -> event.toString().contains(pseudonym().value()));
        assertThat(telemetry.of(Attention.class)).last().extracting(Attention::reason).isEqualTo(Reason.SALUD);
    }

    /** Las demás ramas de la cita con un audio: ver mis citas, pedir cita sin concretar, y la IA afirmando una cita. */
    @Test
    void ningunaRamaDeLaCitaConUnAudioEscribeEnLaAgendaNiEnLosPermisos() {
        AttendMessageService service = service();
        book(service);
        int before = agenda.writes();
        ReminderConsent given = new ReminderConsent(true, "v1", clock.instant());
        consents.record(NORA.id(), pseudonym(), given);

        for (String said : List.of("¿Qué citas tengo?", "Quiero pedir cita", "Quiero cita para un corte", "Anula mi cita",
                "Cámbiame la cita", "Sí", "Vale, confírmala", "No me mandes más recordatorios")) {
            transcription.hearing(said);
            service.attend(note());
        }
        claude.replyingWith("Hecho, te he reservado el corte para mañana a las 10:00.");
        transcription.hearing("Pues resérvame lo que tengas");
        service.attend(note());

        assertThat(agenda.writes()).as("ninguna escritura en la agenda").isEqualTo(before);
        assertThat(upcoming()).hasSize(1);
        assertThat(consents.consent(NORA.id(), pseudonym())).as("ni en los permisos").contains(given);
        assertThat(texts()).as("lo que afirma la IA no se envía").noneMatch(text -> text.contains("te he reservado"));
    }

    /** El almacén de uso en memoria, que falla donde el test le diga. */
    private static final class FlakyUsage extends InMemoryUsageRepository {

        private boolean failStamps;
        private boolean stampThenFail;
        private boolean failUnmark;

        @Override
        public Optional<Instant> stampOnce(String key, Instant now, Instant staleBefore) {
            if (failStamps) {
                throw new IllegalStateException("almacén caído");
            }
            Optional<Instant> found = super.stampOnce(key, now, staleBefore);
            if (stampThenFail) {
                throw new IllegalStateException("respuesta perdida");
            }
            return found;
        }

        @Override
        public void unmark(String key) {
            if (failUnmark) {
                throw new IllegalStateException("almacén caído");
            }
            super.unmark(key);
        }
    }

    /** La agenda en memoria, contando las escrituras de citas. */
    private static final class CountingAgenda extends InMemoryAgenda {

        private final AtomicInteger writes = new AtomicInteger();

        @Override
        public synchronized BookResult book(String key, BusinessId business, String professional, String service,
                Interval interval, AgendaCustomer customer) {
            writes.incrementAndGet();
            return super.book(key, business, professional, service, interval, customer);
        }

        @Override
        public synchronized RescheduleResult reschedule(String key, BusinessId business, String appointmentId,
                Interval interval, AgendaCustomer customer) {
            writes.incrementAndGet();
            return super.reschedule(key, business, appointmentId, interval, customer);
        }

        @Override
        public synchronized CancelResult cancel(String key, BusinessId business, String appointmentId, AgendaCustomer customer) {
            writes.incrementAndGet();
            return super.cancel(key, business, appointmentId, customer);
        }

        int writes() {
            return writes.get();
        }
    }

    /** Reserva por escrito y con su botón un corte para mañana a las 18:00, y devuelve el id de la cita. */
    private String book(AttendMessageService service) {
        service.attend(text("¿Tenéis hueco mañana a las 18:00 para un corte de pelo?"));
        service.attend(press(lastButtons().buttons().getFirst().id()));
        return upcoming().getFirst().id();
    }

    private List<Appointment> upcoming() {
        return agenda.upcoming(NORA.id(), new AgendaCustomer(pseudonym(), CONTACT), clock.instant());
    }

    private OutgoingMessage.Buttons lastButtons() {
        return (OutgoingMessage.Buttons) sent.getLast();
    }

    /** Los textos sin botones que ha mandado el asistente. */
    private List<String> texts() {
        synchronized (sent) {
            return sent.stream().filter(OutgoingMessage.Text.class::isInstance).map(OutgoingMessage::body).toList();
        }
    }

    private List<ConversationTurn> memory() {
        return conversations.recent(NORA.id(), pseudonym(), clock.instant().minus(Duration.ofHours(1)));
    }

    private ContactPseudonym pseudonym() {
        return pseudonymizer.pseudonymOf(NORA.id(), CONTACT);
    }

    private IncomingMessage note() {
        return note(clock.instant());
    }

    private IncomingMessage note(Instant sentAt) {
        return new IncomingMessage("wamid." + sequence.incrementAndGet(), PHONE_NUMBER_ID, CONTACT, MessageType.AUDIO, "", sentAt,
                null, OGG, false);
    }

    private IncomingMessage text(String body) {
        return new IncomingMessage("wamid." + sequence.incrementAndGet(), PHONE_NUMBER_ID, CONTACT, MessageType.TEXT, body,
                clock.instant());
    }

    private IncomingMessage press(String id) {
        return new IncomingMessage("wamid." + sequence.incrementAndGet(), PHONE_NUMBER_ID, CONTACT, MessageType.INTERACTIVE, "",
                clock.instant(), new IncomingMessage.Choice(id, IncomingMessage.Choice.Source.BUTTON));
    }

    /**
     * Una IA que contesta según el mensaje nuevo que le llega (la última línea: lo anterior es la memoria, que cambia
     * según qué audio acabe antes), para los tests con varios audios a la vez.
     */
    private static AiProvider answering(java.util.function.Function<String, String> reply) {
        return new AiProvider() {
            @Override
            public String name() {
                return "claude-vertex";
            }

            @Override
            public String model() {
                return "modelo-de-prueba";
            }

            @Override
            public AiResponse generate(AiRequest request) {
                String prompt = request.customerMessage();
                return new AiResponse(reply.apply(prompt.substring(prompt.lastIndexOf('\n') + 1)), name(),
                        TokenUsage.of(5_000, 300));
            }
        };
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @SafeVarargs
    private static List<AttentionResult> atOnce(Callable<AttentionResult>... tasks) throws Exception {
        try (ExecutorService executor = Executors.newFixedThreadPool(tasks.length)) {
            List<Future<AttentionResult>> futures = new ArrayList<>();
            for (Callable<AttentionResult> task : tasks) {
                futures.add(executor.submit(task));
            }
            List<AttentionResult> results = new ArrayList<>();
            for (Future<AttentionResult> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        }
    }

    private AttendMessageService service() {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        CostCalculator costs = new CostCalculator(pricing);
        QuotaLimits limits = new QuotaLimits(30, new BigDecimal("30"), 80);
        VoiceSettings voice = VoiceSettings.on();
        WhatsAppSender sender = new WhatsAppSender() {
            @Override
            public Optional<String> sendText(Business to, ContactId contact, String text) {
                return sendInteractive(to, contact, new OutgoingMessage.Text(text));
            }

            @Override
            public Optional<String> sendInteractive(Business to, ContactId contact, OutgoingMessage message) {
                if (sendFails) {
                    throw new WhatsAppSendException(WhatsAppSendException.Kind.values()[0], 131000, null);
                }
                sent.add(message);
                return Optional.of("wamid.salida." + sequence.incrementAndGet());
            }
        };
        BookingService booking = new BookingService(agenda, new InMemoryProposalRepository(), usage,
                (business, notice) -> { }, consents, telemetry, clock, MADRID);
        return new AttendMessageService(
                processed,
                pseudonymizer,
                new ConfiguredBusinessRepository(List.of(NORA)),
                pauses,
                new QuotaPolicy(usage, limits, costs),
                new AiProviderChain(List.of(ai), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                sender,
                usage,
                costs,
                (business, notice) -> notices.add(notice),
                notice -> { },
                limits,
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430), aiNotice, null, null, null,
                        "No lo sé seguro. Se lo paso a {negocio} y te contestan."),
                clock,
                telemetry,
                booking,
                conversations,
                new ConversationSettings(Duration.ofHours(24), 8, 600),
                new InMemoryContactActivityRepository(),
                TestControls.inMemory(clock),
                null,
                voice,
                new VoiceNoteService(voice, downloader, transcription, TestVoice.quota(usage, telemetry, clock), telemetry,
                        clock));
    }
}
