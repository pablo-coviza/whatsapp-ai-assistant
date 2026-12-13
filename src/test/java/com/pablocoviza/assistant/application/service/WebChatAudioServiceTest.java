package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.WebChatAudioSettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceChannel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.Transcript;
import com.pablocoviza.assistant.domain.model.WebChatAudio;
import com.pablocoviza.assistant.domain.model.WebChatTranscript;
import com.pablocoviza.assistant.domain.model.WebChatTranscript.Kind;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.FakeTranscription;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WebChatAudioServiceTest {

    private static final BusinessId PABLO = new BusinessId("pablo-coviza");
    private static final YearMonth MONTH = YearMonth.of(2026, 12);
    private static final String IP = "203.0.113.7";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-12T17:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final FakeTranscription transcription = new FakeTranscription();
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<String> operatorNotices = new ArrayList<>();
    private final List<String> businessNotices = new ArrayList<>();

    @Test
    void devuelveElTextoYCuentaLoQueFacturaQuienTranscribe() {
        transcription.hearing("¿Cuánto cuesta el asistente?", "es-es");
        byte[] bytes = new byte[2000];
        java.util.Arrays.fill(bytes, (byte) 7);

        WebChatTranscript transcript = service(5, 10, 100, "1").transcribe(
                new WebChatAudio(PABLO, UUID.randomUUID().toString(), bytes, "audio/webm;codecs=opus",
                        Duration.ofMillis(4200), IP));

        assertThat(transcript).isEqualTo(new WebChatTranscript(Kind.HEARD, "¿Cuánto cuesta el asistente?"));
        assertThat(transcription.calls()).singleElement().satisfies(call -> {
            assertThat(call.bytes()).isEqualTo(2000);
            assertThat(call.mimeType()).isEqualTo("audio/webm;codecs=opus");
            assertThat(call.durationMs()).isEqualTo(4200);
        });
        // 5 s facturados a 0,016 $ el minuto: 1.333 µ$, a 0,90 €/$.
        assertThat(usage.businessUsage(PABLO, MONTH).voiceCost()).isEqualByComparingTo("0.0012");
        assertThat(usage.businessUsage(PABLO, MONTH).aiCost()).isEqualByComparingTo("0");
        VoiceTranscription event = telemetry.of(VoiceTranscription.class).getFirst();
        assertThat(event.channel()).isEqualTo(VoiceChannel.WEB);
        assertThat(event.result()).isEqualTo(TranscriptionResult.OK);
        assertThat(event.business()).isEqualTo(PABLO);
        assertThat(event.billedSeconds()).isEqualTo(5);
        assertThat(event.language()).isEqualTo("es-es");
        assertThat(event.bytes()).isEqualTo(2000);
        assertThat(event.downloadMs()).isNull();
        assertThat(event.costUsdMicros()).isEqualByComparingTo("1333.333333");
        assertThat(bytes).as("el audio se borra al salir").containsOnly(0);
    }

    @Test
    void cortaUnaConversacionAlPasarSuTopeDelDiaSinTranscribir() {
        WebChatAudioService service = service(2, 10, 100, "1");
        String conversation = UUID.randomUUID().toString();

        service.transcribe(audio(conversation, IP));
        service.transcribe(audio(conversation, IP));
        WebChatTranscript third = service.transcribe(audio(conversation, IP));

        assertThat(third).isEqualTo(WebChatTranscript.of(Kind.LIMIT));
        assertThat(transcription.calls()).hasSize(2);
        assertThat(results()).containsExactly(TranscriptionResult.OK, TranscriptionResult.OK,
                TranscriptionResult.TOPE_CONTACTO);
        // Otra conversación sigue pudiendo hablar, y mañana la misma también.
        assertThat(service.transcribe(audio(UUID.randomUUID().toString(), IP)).kind()).isEqualTo(Kind.HEARD);
        clock.advance(Duration.ofDays(1));
        assertThat(service.transcribe(audio(conversation, IP)).kind()).isEqualTo(Kind.HEARD);
    }

    @Test
    void cortaUnaIpAlPasarSuTopeAunqueCambieDeConversacion() {
        WebChatAudioService service = service(5, 2, 100, "1");

        service.transcribe(audio(UUID.randomUUID().toString(), IP));
        service.transcribe(audio(UUID.randomUUID().toString(), IP));
        WebChatTranscript third = service.transcribe(audio(UUID.randomUUID().toString(), IP));

        assertThat(third.kind()).isEqualTo(Kind.LIMIT);
        assertThat(transcription.calls()).hasSize(2);
        assertThat(results()).last().isEqualTo(TranscriptionResult.TOPE_IP);
        assertThat(service.transcribe(audio(UUID.randomUUID().toString(), "198.51.100.9")).kind()).isEqualTo(Kind.HEARD);
    }

    @Test
    void cortaElChatEnteroAlPasarSuTopeDelDiaYAvisaAPabloUnaVez() {
        WebChatAudioService service = service(5, 10, 2, "1");

        service.transcribe(audio(UUID.randomUUID().toString(), "198.51.100.1"));
        service.transcribe(audio(UUID.randomUUID().toString(), "198.51.100.2"));
        WebChatTranscript third = service.transcribe(audio(UUID.randomUUID().toString(), "198.51.100.3"));
        service.transcribe(audio(UUID.randomUUID().toString(), "198.51.100.4"));

        assertThat(third.kind()).isEqualTo(Kind.LIMIT);
        assertThat(transcription.calls()).hasSize(2);
        assertThat(results()).endsWith(TranscriptionResult.TOPE_DIA, TranscriptionResult.TOPE_DIA);
        assertThat(operatorNotices).singleElement().asString().contains("tope de 2 audios hoy");
        assertThat(businessNotices).isEmpty();
    }

    @Test
    void losAudiosNoGastanElCupoDeMensajesEscritosNiAlReves() {
        WebChatAudioService service = service(1, 10, 100, "1");
        String conversation = UUID.randomUUID().toString();
        // El contador de mensajes escritos de esa conversación, lleno.
        usage.incrementContactMessages(PABLO, TestPrivacyKeys.pseudonymizer().webPseudonymOf(conversation), java.time.LocalDate.now(clock));

        assertThat(service.transcribe(audio(conversation, IP)).kind()).isEqualTo(Kind.HEARD);
        assertThat(usage.incrementContactMessages(PABLO, TestPrivacyKeys.pseudonymizer().webPseudonymOf(conversation),
                java.time.LocalDate.now(clock))).as("el audio no ha sumado al contador de lo escrito").isEqualTo(2);
    }

    @Test
    void alPasarElTopeDeVozDelMesDejaDeTranscribirYAvisaSoloAPablo() {
        // 0,001 € de tope: el primer audio (0,0012 €) lo cruza.
        WebChatAudioService service = service(5, 10, 100, "0.001");

        WebChatTranscript first = service.transcribe(audio(UUID.randomUUID().toString(), IP));
        WebChatTranscript second = service.transcribe(audio(UUID.randomUUID().toString(), IP));

        assertThat(first.kind()).isEqualTo(Kind.HEARD);
        assertThat(second.kind()).isEqualTo(Kind.LIMIT);
        assertThat(transcription.calls()).hasSize(1);
        assertThat(results()).containsExactly(TranscriptionResult.OK, TranscriptionResult.TOPE_VOZ_MES);
        assertThat(operatorNotices).singleElement().asString().contains("Tope de voz del mes alcanzado");
        assertThat(businessNotices).as("no hay un negocio detrás al que avisar").isEmpty();
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::kind)
                .containsExactly(QuotaKind.VOZ_80, QuotaKind.VOZ_100);
    }

    @Test
    void unAudioQueNoValeNoGastaElCupoDeNadie() {
        WebChatAudioService service = service(1, 1, 1, "1");
        String conversation = UUID.randomUUID().toString();

        assertThat(service.transcribe(new WebChatAudio(PABLO, conversation, new byte[100], "video/mp4",
                Duration.ofSeconds(3), IP)).kind()).isEqualTo(Kind.UNSUPPORTED);
        assertThat(service.transcribe(new WebChatAudio(PABLO, conversation, new byte[0], "audio/webm",
                Duration.ofSeconds(3), IP)).kind()).isEqualTo(Kind.UNSUPPORTED);
        assertThat(service.transcribe(new WebChatAudio(PABLO, conversation, new byte[100], "audio/webm",
                Duration.ofMillis(30_001), IP)).kind()).isEqualTo(Kind.TOO_LONG);
        assertThat(service.transcribe(new WebChatAudio(PABLO, conversation, new byte[4097], "audio/mp4",
                Duration.ofSeconds(3), IP)).kind()).isEqualTo(Kind.TOO_LONG);

        assertThat(transcription.calls()).isEmpty();
        assertThat(results()).containsExactly(TranscriptionResult.FORMATO, TranscriptionResult.FORMATO,
                TranscriptionResult.DEMASIADO_LARGO, TranscriptionResult.DEMASIADO_GRANDE);
        // Con el cupo intacto, el siguiente audio que sí vale se transcribe.
        assertThat(service.transcribe(audio(conversation, IP)).kind()).isEqualTo(Kind.HEARD);
    }

    @Test
    void siNoSeEntiendeNadaLoDiceYLoCobra() {
        transcription.hearing("   ");

        WebChatTranscript transcript = service(5, 10, 100, "1").transcribe(audio(UUID.randomUUID().toString(), IP));

        assertThat(transcript).isEqualTo(WebChatTranscript.of(Kind.UNCLEAR));
        assertThat(results()).containsExactly(TranscriptionResult.VACIA);
        assertThat(usage.businessUsage(PABLO, MONTH).voiceCost()).isEqualByComparingTo("0.0012");
    }

    @Test
    void unErrorClaroAlTranscribirNoSeCobraYUnaLlamadaSinRespuestaSi() {
        WebChatAudioService service = service(5, 10, 100, "1");
        transcription.thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.ERROR, 0));

        assertThat(service.transcribe(audio(UUID.randomUUID().toString(), IP)).kind()).isEqualTo(Kind.FAILED);
        assertThat(usage.businessUsage(PABLO, MONTH).voiceCost()).isEqualByComparingTo("0");

        transcription.thenAnswer(new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.SIN_RESPUESTA, 1));
        assertThat(service.transcribe(audio(UUID.randomUUID().toString(), IP)).kind()).isEqualTo(Kind.FAILED);
        // Un intento sin respuesta puede haberse cobrado: 60 s, 0,016 $, 0,0144 €.
        assertThat(usage.businessUsage(PABLO, MONTH).voiceCost()).isEqualByComparingTo("0.0144");
        assertThat(results()).containsExactly(TranscriptionResult.TRANSCRIPCION_FALLIDA,
                TranscriptionResult.TRANSCRIPCION_SIN_RESPUESTA);
    }

    @Test
    void cobraLoFacturadoAunqueElNavegadorDigaQueElAudioEsMasCorto() {
        transcription.thenAnswer(new TranscriptionPort.Result.Transcribed(new Transcript("hola", "en-us", 58), 0));

        service(5, 10, 100, "1").transcribe(new WebChatAudio(PABLO, UUID.randomUUID().toString(), new byte[3000],
                "audio/ogg;codecs=opus", Duration.ofSeconds(1), IP));

        // 58 s a 0,016 $ el minuto: 15.466 µ$, 0,01392 €.
        assertThat(usage.businessUsage(PABLO, MONTH).voiceCost()).isEqualByComparingTo("0.01392");
        assertThat(telemetry.of(VoiceTranscription.class).getFirst().language()).isEqualTo("en-us");
    }

    @Test
    void recortaElTextoALoQueAdmiteUnMensajeDelChat() {
        transcription.hearing("palabra ".repeat(100));

        WebChatTranscript transcript = service(5, 10, 100, "1").transcribe(audio(UUID.randomUUID().toString(), IP));

        assertThat(transcript.kind()).isEqualTo(Kind.HEARD);
        assertThat(transcript.text()).hasSizeLessThanOrEqualTo(500).startsWith("palabra palabra");
    }

    @Test
    void siElAlmacenDeLosTopesFallaContestaQueNoHaPodidoYNoTranscribe() {
        InMemoryUsageRepository broken = new InMemoryUsageRepository() {
            @Override
            public int incrementContactMessages(BusinessId business,
                    com.pablocoviza.assistant.domain.model.ContactPseudonym contact, java.time.LocalDate day) {
                throw new IllegalStateException("sin almacén");
            }
        };
        byte[] bytes = new byte[500];
        java.util.Arrays.fill(bytes, (byte) 3);

        WebChatTranscript transcript = service(broken, 5, 10, 100, "1").transcribe(new WebChatAudio(PABLO,
                UUID.randomUUID().toString(), bytes, "audio/webm", Duration.ofSeconds(3), IP));

        assertThat(transcript.kind()).isEqualTo(Kind.FAILED);
        assertThat(transcription.calls()).isEmpty();
        assertThat(results()).containsExactly(TranscriptionResult.SIN_RESERVA);
        assertThat(bytes).containsOnly(0);
    }

    @Test
    void niElTextoNiLaIpNiLaConversacionSalenEnLosEventosNiAlImprimir() {
        transcription.hearing("me duele la rodilla izquierda");
        String conversation = UUID.randomUUID().toString();
        WebChatAudio audio = audio(conversation, IP);

        WebChatTranscript transcript = service(5, 10, 100, "1").transcribe(audio);

        assertThat(telemetry.events().toString()).doesNotContain("rodilla", IP, conversation);
        assertThat(audio.toString()).doesNotContain(IP, conversation);
        assertThat(transcript.toString()).doesNotContain("rodilla");
        assertThat(telemetry.of(VoiceTranscription.class)).allSatisfy(e -> assertThat(e.messageRef()).isNotBlank());
    }

    @Test
    void unChatSinElAudioEncendidoNoExiste() {
        WebChatAudioService service = service(5, 10, 100, "1");

        assertThat(service.audio(PABLO)).isPresent();
        assertThat(service.audio(new BusinessId("peluqueria-lola"))).isEmpty();
        assertThatThrownBy(() -> service.transcribe(new WebChatAudio(new BusinessId("peluqueria-lola"),
                UUID.randomUUID().toString(), new byte[10], "audio/webm", Duration.ofSeconds(1), IP)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private List<TranscriptionResult> results() {
        return telemetry.of(VoiceTranscription.class).stream().map(VoiceTranscription::result).toList();
    }

    private static WebChatAudio audio(String conversation, String ip) {
        return new WebChatAudio(PABLO, conversation, new byte[1500], "audio/webm;codecs=opus", Duration.ofMillis(4200), ip);
    }

    private WebChatAudioService service(int perConversation, int perIp, int perDay, String budgetEur) {
        return service(usage, perConversation, perIp, perDay, budgetEur);
    }

    private WebChatAudioService service(InMemoryUsageRepository usage, int perConversation, int perIp, int perDay,
            String budgetEur) {
        Pricing pricing = new Pricing(Map.of("claude-vertex", new ModelPrice(new BigDecimal("0.10"), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal("0.50"))),
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"),
                        new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000, new BigDecimal("0.016"));
        WebChatSettings chat = new WebChatSettings(PABLO, "Pablo Coviza", "Eres el asistente de la web de Pablo.",
                "Ahora no puedo contestar bien.", "Por hoy no puedo contestar más.", 700, 500, 6, 600, 40, 300,
                new QuotaLimits(30, new BigDecimal("10"), 80, 200), false, null);
        WebChatAudioSettings audio = new WebChatAudioSettings(PABLO, Duration.ofSeconds(30), 4096, perConversation, perIp,
                perDay, new BigDecimal(budgetEur), 80, List.of("es-ES", "en-US"), 500);
        return new WebChatAudioService(List.of(new WebChatAudioService.AudioChat(chat, audio, transcription)),
                TestPrivacyKeys.pseudonymizer(), usage, new CostCalculator(pricing),
                (business, notice) -> businessNotices.add(business.name() + ": " + notice),
                notice -> operatorNotices.add(notice.subject() + ": " + notice.text()), telemetry, clock);
    }
}
