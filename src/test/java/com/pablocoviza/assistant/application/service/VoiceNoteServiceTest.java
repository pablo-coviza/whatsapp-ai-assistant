package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.service.VoiceNoteService.Outcome;
import com.pablocoviza.assistant.application.service.VoiceNoteService.Rejection;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.TestVoice;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.MessageType;
import com.pablocoviza.assistant.domain.model.Transcript;
import com.pablocoviza.assistant.support.FakeMediaDownloader;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.MutableClock;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * La etapa de voz (docs/voz/03-diseno.md, apartados 2 y 5): de un audio a su texto, o a por qué no, sin guardar el
 * audio en ningún sitio. La descarga y la transcripción son dobles; los audios se construyen aquí.
 */
class VoiceNoteServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-12T09:15:02Z");
    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890", "i",
            "f", "negocio@negocio.example", null, null, null, null, null, "100000000000999");
    private static final String REF = "v1:Hn3kQ8wZpL2xY7vB0cR5tA";
    private static final ContactPseudonym CONTACT = new ContactPseudonym("seudonimoContacto01");
    private static final MediaRef OGG = new MediaRef("1000000000000987", "audio/ogg; codecs=opus", true);

    private final MutableClock clock = new MutableClock(NOW, ZoneId.of("Europe/Madrid"));
    private final FakeMediaDownloader downloader = new FakeMediaDownloader();
    private final FakeTranscription transcription = new FakeTranscription();
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final VoiceQuota quota = TestVoice.quota(usage, telemetry, clock);
    private VoiceSettings settings = VoiceSettings.on();

    @Test
    void escuchaUnaNotaYDevuelveSuTexto() {
        transcription.hearing("¿Cuánto cuesta el carnet B?", "es-es");

        Outcome outcome = service().listen(NORA, CONTACT, audio(OGG), REF, false);

        assertThat(outcome).isInstanceOfSatisfying(Outcome.Heard.class, heard -> {
            assertThat(heard.text()).isEqualTo("¿Cuánto cuesta el carnet B?");
            assertThat(heard.toString()).as("el texto no se imprime").doesNotContain("carnet");
        });
        assertThat(downloader.calls()).singleElement().satisfies(call -> {
            assertThat(call.business()).isEqualTo(NORA);
            assertThat(call.media()).isEqualTo(OGG);
            assertThat(call.deadline()).as("el plazo de la etapa: 12 s").isEqualTo(NOW.plusSeconds(12));
        });
        assertThat(transcription.calls()).singleElement().satisfies(call -> {
            assertThat(call.durationMs()).isEqualTo(5_000);
            assertThat(call.mimeType()).isEqualTo("audio/ogg; codecs=opus");
        });
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().satisfies(event -> {
            assertThat(event.business()).isEqualTo(NORA.id());
            assertThat(event.messageRef()).isEqualTo(REF);
            assertThat(event.result()).isEqualTo(TranscriptionResult.OK);
            assertThat(event.voiceNote()).isTrue();
            assertThat(event.duration()).isEqualTo(Duration.ofSeconds(5));
            assertThat(event.billedSeconds()).isEqualTo(5);
            assertThat(event.language()).isEqualTo("es-es");
            assertThat(event.bytes()).isEqualTo(downloader.lastBytes().length);
            assertThat(event.downloadMs()).isNotNull();
            assertThat(event.transcriptionMs()).isNotNull();
        });
    }

    /** El audio solo vive mientras se transcribe: al acabar, sus bytes se borran, también si algo falla. */
    @Test
    void alAcabarElAudioSeBorraDeLaMemoria() {
        service().listen(NORA, CONTACT, audio(OGG), REF, false);
        assertThat(downloader.lastBytes()).as("transcrito").containsOnly(0);

        transcription.failing(TranscriptionPort.Failure.ERROR, 0);
        service().listen(NORA, CONTACT, audio(OGG), REF, false);
        assertThat(downloader.lastBytes()).as("con la transcripción fallando").containsOnly(0);

        downloader.note(Duration.ofSeconds(59));
        service().listen(NORA, CONTACT, audio(OGG), REF, false);
        assertThat(downloader.lastBytes()).as("demasiado largo").containsOnly(0);

        downloader.note(Duration.ofSeconds(5));
        long reserved = quota.contactSeconds(NORA, CONTACT);
        VoiceNoteService breaking = new VoiceNoteService(settings, downloader, (clip, deadline) -> {
            throw new IllegalStateException("un adaptador que lanza");
        }, quota, telemetry, clock);
        assertThat(breaking.listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        assertThat(downloader.lastBytes()).as("con un adaptador que lanza").containsOnly(0);
        assertThat(quota.contactSeconds(NORA, CONTACT)).as("y la reserva del contacto vuelve").isEqualTo(reserved);
    }

    /** Una nota de 1 minuto da unos 900 caracteres; lo que pase de 1.500 se corta antes de entrar en la atención. */
    @Test
    void unaTranscripcionMuyLargaEntraCortada() {
        transcription.hearing("a".repeat(1_499) + "BC");

        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isInstanceOfSatisfying(Outcome.Heard.class,
                heard -> assertThat(heard.text()).hasSize(1_500).endsWith("aB"));
    }

    @Test
    void sinTextoDevuelveVacioYLoApunta() {
        transcription.hearing("   ");

        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isInstanceOfSatisfying(Outcome.Heard.class,
                heard -> assertThat(heard.text()).isEmpty());
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.VACIA);
    }

    /** Solo OGG con Opus (decidido por Pablo): un MP3 o un M4A reenviado ni se descarga. */
    @Test
    void otroFormatoNoSeDescarga() {
        for (String mime : List.of("audio/mpeg", "audio/mp4", "audio/aac", "audio/amr", "")) {
            assertThat(service().listen(NORA, CONTACT, audio(new MediaRef("1000000000000987", mime, false)), REF, false))
                    .as(mime).isEqualTo(new Outcome.Rejected(Rejection.NO_ADMITIDO, 0));
        }
        assertThat(downloader.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).hasSize(5).allSatisfy(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.FORMATO);
            assertThat(event.voiceNote()).isFalse();
            assertThat(event.duration()).isNull();
        });
    }

    /** Un audio sin referencia válida, o que llega con el error 131052, es una descarga fallida sin llamar a Meta. */
    @Test
    void sinReferenciaOConElErrorDeMetaEsUnaDescargaFallida() {
        IncomingMessage noRef = new IncomingMessage("wamid.1", "1234567890", new ContactId("34600000001"), MessageType.AUDIO,
                "", NOW, null, null, false);
        IncomingMessage metaFailed = new IncomingMessage("wamid.2", "1234567890", new ContactId("34600000001"),
                MessageType.AUDIO, "", NOW, null, OGG, true);

        assertThat(service().listen(NORA, CONTACT, noRef, REF, false)).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        assertThat(service().listen(NORA, CONTACT, metaFailed, REF, false)).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        assertThat(downloader.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).extracting(VoiceTranscription::result)
                .containsExactly(TranscriptionResult.DESCARGA_FALLIDA, TranscriptionResult.DESCARGA_FALLIDA);
    }

    @Test
    void siLaDescargaFallaNoSeTranscribe() {
        for (MediaDownloader.Failure failure : MediaDownloader.Failure.values()) {
            downloader.failing(failure);

            assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).as(failure.name())
                    .isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        }
        assertThat(transcription.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).extracting(VoiceTranscription::result).containsExactly(
                TranscriptionResult.DESCARGA_FALLIDA, TranscriptionResult.DESCARGA_FALLIDA,
                TranscriptionResult.DESCARGA_FALLIDA, TranscriptionResult.SIN_PLAZO);
    }

    /** Un fichero de más de 1 MiB casi siempre es un audio largo: recibe esa respuesta, no la de «reenvíamelo». */
    @Test
    void unAudioQuePesaMasDelTopeEsUnAudioLargo() {
        downloader.answering(new MediaDownloader.Result.TooLarge());

        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.LARGO, 0));
        assertThat(transcription.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.DEMASIADO_GRANDE);
    }

    @Test
    void loQueNoEsUnOggLegibleNoSeTranscribe() {
        downloader.bytes("esto dice ser audio/ogg y no lo es".getBytes(java.nio.charset.StandardCharsets.US_ASCII));

        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        assertThat(transcription.calls()).isEmpty();
        assertThat(telemetry.of(VoiceTranscription.class)).singleElement().satisfies(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.FORMATO);
            assertThat(event.bytes()).isEqualTo(34);
            assertThat(event.duration()).isNull();
        });
    }

    /** Tope de 58 s por nota (decidido por Pablo para la fase 1): lo que pase no se transcribe ni se cobra. */
    @Test
    void unaNotaDeMasDe58SegundosNoSeTranscribe() {
        downloader.note(Duration.ofSeconds(57));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isInstanceOf(Outcome.Heard.class);
        downloader.note(Duration.ofSeconds(58));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).as("justo 58 s entra").isInstanceOf(Outcome.Heard.class);

        downloader.note(Duration.ofSeconds(59));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.LARGO, 0));

        assertThat(transcription.calls()).hasSize(2);
        assertThat(telemetry.of(VoiceTranscription.class)).last().satisfies(event -> {
            assertThat(event.result()).isEqualTo(TranscriptionResult.DEMASIADO_LARGO);
            assertThat(event.duration()).isEqualTo(Duration.ofSeconds(59));
            assertThat(event.billedSeconds()).isNull();
        });
    }

    /** En una demo, 30 s por audio. */
    @Test
    void enUnaDemoElTopeEsDe30Segundos() {
        downloader.note(Duration.ofSeconds(40));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, true)).isEqualTo(new Outcome.Rejected(Rejection.LARGO, 0));
        assertThat(transcription.calls()).isEmpty();

        downloader.note(Duration.ofSeconds(30));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, true)).isInstanceOf(Outcome.Heard.class);
        downloader.note(Duration.ofSeconds(40));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).as("fuera de una demo, 40 s entran")
                .isInstanceOf(Outcome.Heard.class);
    }

    /** Si la transcripción falla, vuelve con las llamadas que se quedaron sin respuesta, para contarlas. */
    @Test
    void siLaTranscripcionFallaVuelveConLasLlamadasSinRespuesta() {
        transcription.thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.ERROR, 1))
                .thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.SIN_RESPUESTA, 2))
                .thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.SIN_PLAZO, 0))
                .thenAnswer(new TranscriptionPort.Result.Transcribed(new Transcript("hola", "ca-es", 5), 1));

        // Cada llamada sin respuesta se cuenta como 60 s cobrados: 16.000 µ$ (docs/voz/03-diseno.md, 3.13).
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false))
                .isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 1, new BigDecimal("16000.000000")));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false))
                .isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 2, new BigDecimal("32000.000000")));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isInstanceOfSatisfying(Outcome.Heard.class, heard -> {
            assertThat(heard.unansweredAttempts()).isEqualTo(1);
            assertThat(heard.billedSeconds()).isEqualTo(5);
            assertThat(heard.language()).isEqualTo("ca-es");
            assertThat(heard.voiceCostUsdMicros()).as("5 s más los 60 s del intento sin respuesta").isEqualByComparingTo("17333.333333");
        });
        assertThat(telemetry.of(VoiceTranscription.class)).extracting(event -> event.costUsdMicros().stripTrailingZeros())
                .containsExactly(new BigDecimal("16000").stripTrailingZeros(), new BigDecimal("32000").stripTrailingZeros(),
                        BigDecimal.ZERO, new BigDecimal("17333.333333"));
        assertThat(quota.contactSeconds(NORA, CONTACT)).as("60 + 60 de las dos sin respuesta, 0 del plazo y 5 de la buena")
                .isEqualTo(125);
        assertThat(telemetry.of(VoiceTranscription.class)).extracting(VoiceTranscription::result).containsExactly(
                TranscriptionResult.TRANSCRIPCION_FALLIDA, TranscriptionResult.TRANSCRIPCION_SIN_RESPUESTA,
                TranscriptionResult.SIN_PLAZO, TranscriptionResult.OK);
    }

    /**
     * Como mucho N audios a la vez por instancia (4; aquí 2): el turno se coge antes de descargar. El siguiente
     * espera el suyo dentro del plazo y, si no le llega, recibe «no he podido escuchar» sin descargar nada.
     */
    @Test
    void elAudioQueNoTieneTurnoEsperaYSinPlazoNoDescarga() throws Exception {
        settings = VoiceSettings.on().withLimits(new VoiceSettings.Limits(Duration.ofSeconds(58), Duration.ofSeconds(30),
                Duration.ofMillis(400), 2, 1_500));
        CountDownLatch inside = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        transcription.whileTranscribing(() -> {
            inside.countDown();
            await(release);
        });
        VoiceNoteService service = service();
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Outcome> first = pool.submit(() -> service.listen(NORA, CONTACT, audio(OGG), REF, false));
            Future<Outcome> second = pool.submit(() -> service.listen(NORA, CONTACT, audio(OGG), REF, false));
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();

            Outcome third = service.listen(NORA, CONTACT, audio(OGG), REF, false);

            assertThat(third).isEqualTo(new Outcome.Rejected(Rejection.FALLIDO, 0));
            assertThat(downloader.calls()).as("sin turno no se descarga").hasSize(2);
            assertThat(telemetry.of(VoiceTranscription.class)).singleElement().extracting(VoiceTranscription::result)
                    .isEqualTo(TranscriptionResult.SIN_PLAZO);

            // Otro que llega mientras tanto espera su turno y entra en cuanto uno acaba.
            Future<Outcome> fourth = pool.submit(() -> service.listen(NORA, CONTACT, audio(OGG), REF, false));
            Thread.sleep(100);
            transcription.whileTranscribing(() -> { });
            release.countDown();
            assertThat(first.get(5, TimeUnit.SECONDS)).isInstanceOf(Outcome.Heard.class);
            assertThat(second.get(5, TimeUnit.SECONDS)).isInstanceOf(Outcome.Heard.class);
            assertThat(fourth.get(5, TimeUnit.SECONDS)).as("esperó su turno").isInstanceOf(Outcome.Heard.class);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    /**
     * Si el tope mensual de voz se cruza mientras la nota esperaba su turno, ya no se descarga: recibe el texto del
     * tope y su reserva vuelve entera (revisión del 12/11/2026).
     */
    @Test
    void siElTopeDelMesSeCruzaMientrasEsperaTurnoLaNotaYaNoSeDescarga() {
        assertThat(service().listen(NORA, CONTACT, audio(OGG), REF, false)).isInstanceOf(Outcome.Heard.class);
        long before = quota.contactSeconds(NORA, CONTACT);
        int downloads = downloader.calls().size();
        VoiceQuota crossing = new VoiceQuota(settings.limits(), usage, null, null, null, telemetry, clock) {
            @Override
            public java.util.Optional<Denial> stillOpen(Reservation reservation) {
                return java.util.Optional.of(Denial.TOPE_MES);
            }
        };
        VoiceNoteService service = new VoiceNoteService(settings, downloader, transcription, crossing, telemetry, clock);

        assertThat(service.listen(NORA, CONTACT, audio(OGG), REF, false)).isEqualTo(new Outcome.Rejected(Rejection.TOPE_MES, 0));

        assertThat(downloader.calls()).hasSize(downloads);
        assertThat(quota.contactSeconds(NORA, CONTACT)).isEqualTo(before);
        assertThat(telemetry.of(VoiceTranscription.class)).last().extracting(VoiceTranscription::result)
                .isEqualTo(TranscriptionResult.TOPE_VOZ_MES);
    }

    private VoiceNoteService service() {
        return new VoiceNoteService(settings, downloader, transcription, quota, telemetry, clock);
    }

    private static IncomingMessage audio(MediaRef media) {
        return new IncomingMessage("wamid.audio", "1234567890", new ContactId("34600000001"), MessageType.AUDIO, "", NOW, null,
                media, false);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
