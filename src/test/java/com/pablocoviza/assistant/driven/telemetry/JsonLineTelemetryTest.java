package com.pablocoviza.assistant.driven.telemetry;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.port.in.SignupUseCase;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AccountResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AttemptResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Attention;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.GuardRule;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Booking;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingEntry;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BookingUnderstood;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.BusinessPause;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitChanged;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.CircuitState;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MediaFailed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Origin;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MessageReceived;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Outcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PauseKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceCategory;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PriceType;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReplyMode;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SendResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Signup;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.SignupStep;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceChannel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChat;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatOutcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatReason;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Webhook;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebhookResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppSend;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WhatsAppStatus;
import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.support.EventSchemas;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Reminder;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReminderVia;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.Panel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelAction;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.PanelResult;

/** Cada evento, con todos sus valores de lista y con los opcionales a null, cumple su JSON Schema. */
class JsonLineTelemetryTest {

    private static final BusinessId NORA = new BusinessId("estudio-nora");
    private static final ContactPseudonym CONTACT = new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe");
    private static final String REF = "v1:Hn3kQ8wZpL2xY7vB0cR5tA";

    private final List<String> lines = new ArrayList<>();
    private final JsonLineTelemetry telemetry = new JsonLineTelemetry(
            "0.1.0-SNAPSHOT", "prd", Clock.fixed(Instant.parse("2026-10-16T09:15:02.481123Z"), ZoneOffset.UTC), lines::add);

    /** Los topes de siempre siguen en cuota v1; los de las notas de voz, con sus unidades, van en la v2. */
    @Test
    void losTopesDeVozVanEnLaVersion2DeCuotaYLosDeSiempreEnLa1() {
        telemetry.record(new QuotaCrossed(NORA, CONTACT, QuotaKind.CONTACTO_DIARIO, new BigDecimal("31"), new BigDecimal("30"),
                QuotaUnit.MENSAJES));
        telemetry.record(new QuotaCrossed(NORA, null, QuotaKind.PRESUPUESTO_CORTE, new BigDecimal("20.1"), new BigDecimal("20"),
                QuotaUnit.EUR));
        telemetry.record(new QuotaCrossed(NORA, CONTACT, QuotaKind.AUDIO_CONTACTO_DIARIO, new BigDecimal("660"),
                new BigDecimal("600"), QuotaUnit.SEGUNDOS));
        telemetry.record(new QuotaCrossed(NORA, null, QuotaKind.NOTAS_DEMO, new BigDecimal("11"), new BigDecimal("10"),
                QuotaUnit.NOTAS));
        telemetry.record(new QuotaCrossed(NORA, null, QuotaKind.VOZ_100, new BigDecimal("3.0026"), new BigDecimal("3"),
                QuotaUnit.EUR));

        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(lines).extracting(line -> line.replaceAll(".*\"schema_version\":(\\d+).*\"tipo\":\"([a-z_0-9]+)\".*\"unidad\":\"([a-z]+)\".*",
                "$2 v$1 $3")).containsExactly("contacto_diario v1 mensajes", "presupuesto_corte v1 eur",
                "audio_contacto_diario v2 segundos", "notas_demo v2 notas", "voz_100 v2 eur");
    }

    @Test
    void cadaEventoCumpleSuEsquema() {
        events().forEach(telemetry::record);

        assertThat(lines).hasSize(events().size());
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        assertThat(lines.getFirst()).contains("\"ts\":\"2026-10-16T09:15:02.481Z\"");
    }

    /**
     * El motivo pausa_negocio solo existe desde atencion v2, cita desde v3, persona desde v4 y queja, insulto y salud
     * desde v5: todos los demás motivos siguen saliendo en v1, como antes. numero_desconectado y demo_saludo, en v9.
     */
    @Test
    void soloLaPausaSaleEnAtencionV2LaCitaEnV3LaPersonaEnV4ElValidadorEnV5YLosDemasTraspasosEnV6() {
        for (Reason reason : Reason.values()) {
            lines.clear();
            telemetry.record(new Attention(NORA, CONTACT, REF, Outcome.SILENCIADO, reason, null, null, null, 0, null,
                    BigDecimal.ZERO, null, false, null, 0, null));

            int expected = switch (reason) {
                case PAUSA_NEGOCIO -> 2;
                case CITA -> 3;
                case PERSONA -> 4;
                case NO_SABE, VALIDADOR -> 5;
                case QUEJA, INSULTO, SALUD -> 6;
                case AGENDA_CAIDA -> 7;
                case EXCLUIDO, CALLADO -> 8;
                case NUMERO_DESCONECTADO, DEMO_SALUDO -> 9;
                case MEDIO_FALLIDO, AUDIO_NO_ADMITIDO, AUDIO_TOPE, AUDIO_FALLIDO, AUDIO_LARGO, AUDIO_VACIO, AUDIO_NO_SABE,
                        AUDIO_REPETIDO, AUDIO_BAJA -> 10;
                default -> 1;
            };
            assertThat(lines).singleElement().asString().contains("\"schema_version\":" + expected);
        }
    }

    /** Con motivo salud el evento atencion no lleva el seudónimo (I10): el esquema v6 lo admite a null. */
    @Test
    void unTraspasoPorSaludSaleSinSeudonimo() {
        telemetry.record(new Attention(NORA, null, REF, Outcome.TRASPASO, Reason.SALUD, null, null, null, 0, 900L,
                BigDecimal.ZERO, 3L, true, null, 0, null));

        assertThat(lines).singleElement().asString().contains("\"contacto\":null", "\"motivo\":\"salud\"");
        assertThat(EventSchemas.errors(lines.getFirst())).isEmpty();
    }

    /** El envío de un traspaso por salud va sin seudónimo (I10): solo el esquema v8 lo admite a null. */
    @Test
    void elEnvioDeUnTraspasoPorSaludSaleSinSeudonimoEnV8() {
        telemetry.record(new WhatsAppSend(NORA, null, REF, null, SendKind.TEXTO, SendReason.FIJA_TRASPASO, SendResult.ACEPTADO,
                null, 120, true));

        assertThat(lines).singleElement().asString().contains("\"contacto\":null", "\"motivo\":\"fija_traspaso\"",
                "\"schema_version\":8");
        assertThat(EventSchemas.errors(lines.getFirst())).isEmpty();
    }

    /** El motivo cita solo existe en whatsapp_envio v2, fija_persona en v3, fija_traspaso en v4 y fija_demo en v7. */
    @Test
    void soloLaCitaSaleEnWhatsappEnvioV2LaPersonaEnV3LaPrudenteEnV4YElTraspasoEnV5() {
        for (SendReason reason : SendReason.values()) {
            lines.clear();
            telemetry.record(new WhatsAppSend(NORA, CONTACT, REF, null, SendKind.LISTA, reason, SendResult.ACEPTADO, null, 1, true));

            int expected = switch (reason) {
                case CITA -> 2;
                case FIJA_PERSONA -> 3;
                case FIJA_NO_SABE, FIJA_VALIDADOR -> 4;
                case FIJA_TRASPASO -> 5;
                case FIJA_AGENDA_CAIDA -> 6;
                case FIJA_DEMO -> 7;
                case FIJA_MEDIO_FALLIDO, FIJA_AUDIO_NO_ADMITIDO, FIJA_AUDIO_TOPE, FIJA_AUDIO_FALLIDO, FIJA_AUDIO_LARGO,
                        FIJA_AUDIO_VACIO, FIJA_AUDIO_NO_SABE, FIJA_AUDIO_BAJA -> 9;
                default -> 1;
            };
            assertThat(lines).singleElement().asString().contains("\"schema_version\":" + expected);
        }
    }

    /**
     * atencion v10 (notas de voz): lleva de dónde vino el mensaje y el coste de la voz, aparte del de la IA. Sale con
     * los motivos nuevos y con cualquier motivo cuando el mensaje vino de un audio; lo demás sigue en su versión.
     */
    @Test
    void laAtencionDeUnAudioSaleEnV10ConSuOrigenYElCosteDeLaVoz() {
        telemetry.record(new Attention(NORA, CONTACT, REF, Outcome.RESPONDIDO, Reason.IA, 1, "gemini-vertex", ReplyMode.NORMAL,
                1, 4200L, new BigDecimal("217.25"), 7L, false, null, 0, null, Origin.AUDIO, new BigDecimal("3200")));
        telemetry.record(new Attention(NORA, CONTACT, REF, Outcome.FIJA, Reason.MEDIO_FALLIDO, null, null, ReplyMode.NORMAL,
                0, 900L, BigDecimal.ZERO, 8L, false, null, 0, null, Origin.TEXTO, BigDecimal.ZERO));
        telemetry.record(new Attention(NORA, CONTACT, REF, Outcome.RESPONDIDO, Reason.IA, 1, "gemini-vertex", ReplyMode.NORMAL,
                1, 4200L, new BigDecimal("217.25"), 9L, false, null, 0, null, Origin.TEXTO, BigDecimal.ZERO));

        assertThat(lines.get(0)).contains("\"schema_version\":10", "\"motivo\":\"ia\"", "\"origen\":\"audio\"",
                "\"coste_ia_usd_micros\":217.25", "\"coste_voz_usd_micros\":3200");
        assertThat(lines.get(1)).contains("\"schema_version\":10", "\"motivo\":\"medio_fallido\"", "\"origen\":\"texto\"",
                "\"coste_voz_usd_micros\":0");
        assertThat(lines.get(2)).as("un texto contestado por la IA sigue en v1, sin campos nuevos")
                .contains("\"schema_version\":1,").doesNotContain("origen", "coste_voz");
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    /** Sin contacto (I10) con un motivo nuevo: v9 también lo admite a null. */
    @Test
    void elEnvioDeUnMedioFallidoSaleEnV9TambienSinSeudonimo() {
        telemetry.record(new WhatsAppSend(NORA, null, REF, null, SendKind.TEXTO, SendReason.FIJA_MEDIO_FALLIDO,
                SendResult.ACEPTADO, null, 120, true));

        assertThat(lines).singleElement().asString().contains("\"contacto\":null", "\"motivo\":\"fija_medio_fallido\"",
                "\"schema_version\":9");
        assertThat(EventSchemas.errors(lines.getFirst())).isEmpty();
    }

    /** La transcripción no lleva texto, ni el id del medio, ni el seudónimo del contacto (I10). */
    @Test
    void laTranscripcionNoLlevaTextoNiContacto() {
        telemetry.record(new VoiceTranscription(NORA, REF, TranscriptionResult.OK, true, Duration.ofMillis(12_480), 13,
                "ca-es", 420L, 1040L, new BigDecimal("3466.6667"), false, 41_230));
        telemetry.record(new VoiceTranscription(NORA, REF, TranscriptionResult.DESCARGA_FALLIDA, false, null, null, null,
                null, null, BigDecimal.ZERO, false, null));

        assertThat(lines).containsExactly(
                "{\"evento\":\"transcripcion\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\",\"resultado\":\"ok\",\"nota_de_voz\":true,"
                        + "\"duracion_s\":12.48,\"segundos_facturados\":13,\"idioma\":\"ca-es\",\"ms_descarga\":420,"
                        + "\"ms_transcripcion\":1040,\"coste_usd_micros\":3466.6667,\"coste_sin_sumar\":false,\"bytes\":41230}",
                "{\"evento\":\"transcripcion\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\",\"resultado\":\"descarga_fallida\",\"nota_de_voz\":false,"
                        + "\"duracion_s\":null,\"segundos_facturados\":null,\"idioma\":null,\"ms_descarga\":null,"
                        + "\"ms_transcripcion\":null,\"coste_usd_micros\":0,\"coste_sin_sumar\":false,\"bytes\":null}");
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
        lines.clear();
        telemetry.record(new VoiceTranscription(NORA, REF, TranscriptionResult.OK, true, Duration.ofSeconds(20), 20,
                "es-es", 1L, 1L, BigDecimal.ZERO, false, 1));
        assertThat(lines.getFirst()).as("sin notación científica").contains("\"duracion_s\":20,");
    }

    /** El audio del chat de la web va en la versión 2, con el canal; el de WhatsApp sigue saliendo igual, en la 1. */
    @Test
    void laTranscripcionDeLaWebLlevaElCanalYLaDeWhatsAppNoCambia() {
        telemetry.record(new VoiceTranscription(NORA, REF, TranscriptionResult.TOPE_IP, true, Duration.ofMillis(4_200),
                null, null, null, null, BigDecimal.ZERO, false, 41_230, VoiceChannel.WEB));
        telemetry.record(new VoiceTranscription(NORA, REF, TranscriptionResult.OK, true, Duration.ofMillis(4_200), 5,
                "en-us", 420L, 1040L, new BigDecimal("1333.3333"), false, 41_230, VoiceChannel.WHATSAPP));

        assertThat(lines.getFirst()).isEqualTo(
                "{\"evento\":\"transcripcion\",\"schema_version\":2,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\",\"resultado\":\"tope_ip\",\"nota_de_voz\":true,"
                        + "\"duracion_s\":4.2,\"segundos_facturados\":null,\"idioma\":null,\"ms_descarga\":null,"
                        + "\"ms_transcripcion\":null,\"coste_usd_micros\":0,\"coste_sin_sumar\":false,\"bytes\":41230,"
                        + "\"canal\":\"web\"}");
        assertThat(lines.get(1)).contains("\"schema_version\":1,").doesNotContain("canal");
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    /** Un 131052 sin id o sin remitente: solo el negocio y el código, sin contacto ni referencia del mensaje. */
    @Test
    void elMedioFallidoSoloLlevaElNegocioYElCodigo() {
        telemetry.record(new MediaFailed(NORA, 131052));

        assertThat(lines).containsExactly("{\"evento\":\"medio_fallido\",\"schema_version\":1,"
                + "\"ts\":\"2026-10-16T09:15:02.481Z\",\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\","
                + "\"negocio\":\"estudio-nora\",\"codigo\":131052}");
        assertThat(EventSchemas.errors(lines.getFirst())).isEmpty();
    }

    @Test
    void laCitaNoLlevaHorasNiIds() {
        lines.clear();
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.HECHA, BookingAction.RESERVAR, "s01",
                BookingEntry.BOTON, 1335));
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.SUGERENCIA, BookingAction.RESERVAR, "s01",
                BookingEntry.TEXTO, null, new BookingUnderstood(true, false, true)));

        assertThat(lines).containsExactly(
                "{\"evento\":\"cita\",\"schema_version\":2,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"contacto\":\"Q2f9xT_k3LmZ0aB7c-RwYe\",\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\","
                        + "\"paso\":\"hecha\",\"accion\":\"reservar\",\"servicio\":\"s01\",\"entrada\":\"boton\","
                        + "\"antelacion_min\":1335,\"entendio_servicio\":null,\"entendio_dia\":null,\"entendio_hora\":null}",
                "{\"evento\":\"cita\",\"schema_version\":2,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"contacto\":\"Q2f9xT_k3LmZ0aB7c-RwYe\",\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\","
                        + "\"paso\":\"sugerencia\",\"accion\":\"reservar\",\"servicio\":\"s01\",\"entrada\":\"texto\","
                        + "\"antelacion_min\":null,\"entendio_servicio\":true,\"entendio_dia\":false,\"entendio_hora\":true}");
    }

    @Test
    void laPausaDelNegocioNoLlevaTextoNiTelefonoSoloSeudonimoYReferencia() {
        lines.clear();
        telemetry.record(new BusinessPause(NORA, CONTACT, REF, PauseKind.ECO_PAUSA, Instant.parse("2026-10-16T21:15:02.481Z")));

        assertThat(lines).singleElement().asString()
                .isEqualTo("{\"evento\":\"pausa_negocio\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"contacto\":\"Q2f9xT_k3LmZ0aB7c-RwYe\",\"ref_mensaje\":\"v1:Hn3kQ8wZpL2xY7vB0cR5tA\","
                        + "\"tipo\":\"eco_pausa\",\"pausa_hasta\":\"2026-10-16T21:15:02.481Z\"}");
    }

    /**
     * El paso ventana y los resultados cancelado, error_meta y numero_de_otro_negocio solo existen en alta v2, y en_curso
     * y limite en v3.
     */
    @Test
    void soloLaVentanaYSusResultadosSalenEnAltaV2YLosTopesEnV3() {
        for (SignupStep step : SignupStep.values()) {
            for (SignupResult result : SignupResult.values()) {
                lines.clear();
                telemetry.record(new Signup(NORA, step, result, null, null, 12));

                boolean v3 = result == SignupResult.EN_CURSO || result == SignupResult.LIMITE;
                boolean v2 = step == SignupStep.VENTANA || result == SignupResult.CANCELADO
                        || result == SignupResult.ERROR_META || result == SignupResult.NUMERO_DE_OTRO_NEGOCIO;
                assertThat(lines).singleElement().asString().contains("\"schema_version\":" + (v3 ? 3 : v2 ? 2 : 1));
                assertThat(EventSchemas.errors(lines.getFirst())).as(lines.getFirst()).isEmpty();
            }
        }
    }

    /** El evento alta lleva el problema del caso de uso con su mismo nombre: ninguno puede quedarse sin resultado. */
    @Test
    void cadaProblemaDelAltaTieneSuResultadoEnElEvento() {
        for (SignupUseCase.Problem problem : SignupUseCase.Problem.values()) {
            assertThat(SignupResult.of(problem).name()).isEqualTo(problem.name());
        }
    }

    @Test
    void laVentanaDelAltaConElCodigoDeMetaNoLlevaNadaMas() {
        telemetry.record(new Signup(NORA, SignupStep.VENTANA, SignupResult.ERROR_META, null, 100, 1));

        assertThat(lines).singleElement().asString()
                .isEqualTo("{\"evento\":\"alta\",\"schema_version\":2,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"paso\":\"ventana\",\"resultado\":\"error_meta\",\"registrado\":null,"
                        + "\"codigo_error_meta\":100,\"latencia_ms\":1}");
    }

    /** El aviso por correo al negocio: el negocio, el tipo y el resultado; nunca el correo, el texto ni el contacto. */
    @Test
    void elAvisoPorCorreoAlNegocioSoloLlevaElNegocioElTipoYElResultado() {
        telemetry.record(new NoticeEmailed(NORA, "persona", NoticeEmailResult.ENVIADO));
        telemetry.record(new NoticeEmailed(NORA, "sin_atender", NoticeEmailResult.ERROR));

        assertThat(lines).containsExactly(
                "{\"evento\":\"aviso_negocio\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"tipo\":\"persona\",\"resultado\":\"enviado\"}",
                "{\"evento\":\"aviso_negocio\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"tipo\":\"sin_atender\",\"resultado\":\"error\"}");
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    @Test
    void laCuentaDeWhatsappNoLlevaIdsDeMetaNiTelefonosSoloElNegocio() {
        telemetry.record(new AccountEvent(NORA, AccountKind.PARTNER_REMOVED, DisconnectReason.COMPANION_INACTIVITY,
                Initiator.SYSTEM, AccountResult.REGISTRADO));
        telemetry.record(new AccountEvent(null, AccountKind.ACCOUNT_OFFBOARDED, null, null, AccountResult.SIN_NEGOCIO));

        assertThat(lines).containsExactly(
                "{\"evento\":\"whatsapp_cuenta\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"estudio-nora\","
                        + "\"tipo\":\"partner_removed\",\"motivo\":\"companion_inactivity\","
                        + "\"iniciado_por\":\"system\",\"resultado\":\"registrado\"}",
                "{\"evento\":\"whatsapp_cuenta\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":null,"
                        + "\"tipo\":\"account_offboarded\",\"motivo\":null,\"iniciado_por\":null,"
                        + "\"resultado\":\"sin_negocio\"}");
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    private static List<TelemetryEvent> events() {
        List<TelemetryEvent> events = new ArrayList<>();
        Arrays.stream(WebhookResult.values()).forEach(r -> events.add(new Webhook(r, r == WebhookResult.SIN_FIRMA ? null : 2143L, 1, 0)));
        Arrays.stream(MessageKind.values()).forEach(k -> events.add(
                new MessageReceived(NORA, CONTACT, REF, k, 38, Instant.parse("2026-10-16T09:15:01Z"), 99_999_999L, false)));
        events.add(new MessageReceived(null, null, REF, MessageKind.AUDIO, 0, null, null, true));
        Arrays.stream(AttemptResult.values()).forEach(r -> events.add(new AiAttempt(NORA, REF, "claude-vertex",
                "claude-haiku-5-5", "claude-haiku-5-5", 1, 1, r, AiStopReason.END_TURN, 1830,
                new TokenUsage(1200, 3000, 500, 95, 0), new BigDecimal("217.2500"), 400, "low", "desactivado")));
        Arrays.stream(AiStopReason.values()).forEach(s -> events.add(new AiAttempt(NORA, REF, "gemini-vertex",
                "gemini-modelo", null, 2, 1, AttemptResult.OK, s, 2410, TokenUsage.of(300, 20), BigDecimal.ZERO, 150,
                null, null)));
        for (Outcome o : Outcome.values()) {
            for (Reason r : Reason.values()) {
                events.add(new Attention(NORA, CONTACT, REF, o, r, 1, "claude-vertex", ReplyMode.CORTO, 2, 3920L,
                        new BigDecimal("715.0000"), 412L, false, null, 0, null));
                events.add(new Attention(NORA, CONTACT, REF, o, r, 1, "claude-vertex", ReplyMode.CORTO, 2, 3920L,
                        new BigDecimal("715.0000"), 412L, false, null, 1, GuardRule.IMPORTE));
            }
        }
        for (Reason r : Reason.values()) {
            events.add(new Attention(NORA, null, REF, Outcome.FIJA, r, null, null, null, 0, null, BigDecimal.ZERO, null,
                    false, null, 0, null, Origin.AUDIO, new BigDecimal("266.6667")));
        }
        events.add(new MediaFailed(NORA, 131052));
        for (TranscriptionResult r : TranscriptionResult.values()) {
            // Los topes por IP y del chat entero son solo del micrófono de la web: en WhatsApp no existen (v1).
            boolean webOnly = r == TranscriptionResult.TOPE_IP || r == TranscriptionResult.TOPE_DIA;
            if (!webOnly) {
                events.add(new VoiceTranscription(NORA, REF, r, true, Duration.ofMillis(12_480), 13, "es-es", 420L, 1040L,
                        new BigDecimal("3466.6667"), false, 41_230));
                events.add(new VoiceTranscription(NORA, REF, r, false, null, null, null, null, null, BigDecimal.ZERO, true,
                        null));
            }
            events.add(new VoiceTranscription(NORA, REF, r, true, Duration.ofMillis(4_200), 5, "en-us", null, 1040L,
                    new BigDecimal("1333.3333"), false, 41_230, VoiceChannel.WEB));
        }
        events.add(new Attention(null, null, REF, Outcome.IGNORADO, Reason.ERROR, null, null, null, 0, null,
                BigDecimal.ZERO, null, false, "org.springframework.web.client.HttpClientErrorException$BadRequest", 0,
                null));
        Stream.of(SendReason.values()).forEach(r -> Stream.of(SendResult.values()).forEach(res -> events.add(
                new WhatsAppSend(NORA, CONTACT, REF, res == SendResult.ACEPTADO ? REF : null, SendKind.TEXTO, r, res,
                        res == SendResult.ERROR_CLIENTE ? 131047 : null, 310, true))));
        Arrays.stream(SendKind.values()).forEach(k -> events.add(
                new WhatsAppSend(NORA, CONTACT, null, null, k, SendReason.IA, SendResult.ACEPTADO, null, 1, true)));
        Arrays.stream(QuotaKind.values()).forEach(k -> events.add(new QuotaCrossed(NORA,
                k == QuotaKind.CONTACTO_DIARIO ? CONTACT : null, k, new BigDecimal("24.03"), new BigDecimal("24"),
                k == QuotaKind.CONTACTO_DIARIO ? QuotaUnit.MENSAJES : QuotaUnit.EUR)));
        for (CircuitState from : CircuitState.values()) {
            events.add(new CircuitChanged("claude-vertex", from, CircuitState.ABIERTO));
        }
        Arrays.stream(DeliveryStatus.State.values()).forEach(s -> events.add(new WhatsAppStatus(NORA, REF, s,
                Instant.parse("2026-10-16T09:15:05Z"), s == DeliveryStatus.State.FAILED ? 131047 : null, false,
                PriceCategory.SERVICE, PriceType.FREE_CUSTOMER_SERVICE)));
        Arrays.stream(PriceCategory.values()).forEach(c -> Arrays.stream(PriceType.values()).forEach(t -> events.add(
                new WhatsAppStatus(NORA, REF, DeliveryStatus.State.SENT, null, null, true, c, t))));
        events.add(new WhatsAppStatus(null, REF, DeliveryStatus.State.READ, null, null, null, null, null));
        Arrays.stream(BookingStep.values()).forEach(step -> Arrays.stream(BookingEntry.values()).forEach(entry -> {
            events.add(new Booking(NORA, CONTACT, REF, step, BookingAction.CAMBIAR, "s01", entry, 99_999));
            events.add(new Booking(NORA, CONTACT, REF, step, null, null, entry, null));
            events.add(new Booking(NORA, CONTACT, REF, step, BookingAction.RESERVAR, "s02", entry, null,
                    new BookingUnderstood(false, true, false)));
        }));
        Arrays.stream(BookingAction.values()).forEach(a -> events.add(
                new Booking(NORA, CONTACT, REF, BookingStep.HECHA, a, "s06", BookingEntry.BOTON, 0)));
        Arrays.stream(PauseKind.values()).forEach(k -> {
            events.add(new BusinessPause(NORA, CONTACT, REF, k, Instant.parse("2026-10-16T21:15:02Z")));
            events.add(new BusinessPause(NORA, CONTACT, REF, k, null));
        });
        BusinessId web = new BusinessId("pablo-coviza");
        Arrays.stream(WebChatOutcome.values()).forEach(o -> Arrays.stream(WebChatReason.values()).forEach(r -> {
            events.add(new WebChat(web, CONTACT, REF, o, r, 1, "gemini-vertex", ReplyMode.NORMAL, 1, 500, 6,
                    99_999_999L, new BigDecimal("912.5"), null, 0, null));
            events.add(new WebChat(web, CONTACT, REF, o, r, 1, "gemini-vertex", ReplyMode.NORMAL, 2, 500, 6,
                    99_999_999L, new BigDecimal("912.5"), null, 2, GuardRule.TELEFONO));
            events.add(new WebChat(web, null, REF, o, r, null, null, null, 0, 0, 0, 0, BigDecimal.ZERO,
                    "java.lang.IllegalStateException", 0, null));
        }));
        Arrays.stream(SignupStep.values()).forEach(step -> Arrays.stream(SignupResult.values()).forEach(result -> {
            events.add(new Signup(NORA, step, result, result == SignupResult.OK ? true : null, null, 2840));
            events.add(new Signup(null, step, result, null, 133016, 0));
            events.add(new Signup(NORA, step, result, false, 100, 99_999_999));
        }));
        Arrays.stream(AccountKind.values()).forEach(k -> Arrays.stream(AccountResult.values()).forEach(r -> {
            events.add(new AccountEvent(NORA, k, DisconnectReason.ACCOUNT_DISCONNECTED, Initiator.USER, r));
            events.add(new AccountEvent(null, k, null, null, r));
        }));
        Arrays.stream(DisconnectReason.values()).forEach(reason -> Arrays.stream(Initiator.values()).forEach(initiator ->
                events.add(new AccountEvent(NORA, AccountKind.PARTNER_REMOVED, reason, initiator, AccountResult.REGISTRADO))));
        Arrays.stream(PanelAction.values()).forEach(a -> Arrays.stream(PanelResult.values()).forEach(r -> {
            events.add(new Panel(NORA, a, r));
            events.add(new Panel(null, a, r));
        }));
        Arrays.stream(ReminderVia.values()).forEach(v -> Arrays.stream(ReminderResult.values()).forEach(r -> {
            events.add(new Reminder(NORA, CONTACT, v, r, r == ReminderResult.ERROR ? 131047 : null, 960));
            events.add(new Reminder(NORA, CONTACT, v, r, null, 0));
        }));
        return events;
    }

    /** Los pasos asiste y permiso y la entrada plantilla (los recordatorios) solo existen en cita v3. */
    @Test
    void laCitaSaleEnV3SoloConLosPasosYLaEntradaDeLosRecordatorios() {
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.ASISTE, null, "s01", BookingEntry.PLANTILLA, null));
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.PERMISO, null, null, BookingEntry.BOTON, null));
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.DIAS, BookingAction.CAMBIAR, "s01", BookingEntry.PLANTILLA, null));
        telemetry.record(new Booking(NORA, CONTACT, REF, BookingStep.HECHA, BookingAction.RESERVAR, "s01", BookingEntry.BOTON, 1335));

        assertThat(lines).extracting(l -> l.contains("\"schema_version\":3")).containsExactly(true, true, true, false);
        lines.forEach(line -> assertThat(EventSchemas.errors(line)).as(line).isEmpty());
    }

    @Test
    void elAltaNoLlevaNiElCodeNiElTokenNiLosIdsDeMeta() {
        lines.clear();
        telemetry.record(new Signup(new BusinessId("barberia-centro"), SignupStep.CANJE, SignupResult.OK, true, null, 2840));

        assertThat(lines).singleElement().asString()
                .isEqualTo("{\"evento\":\"alta\",\"schema_version\":1,\"ts\":\"2026-10-16T09:15:02.481Z\","
                        + "\"app_version\":\"0.1.0-SNAPSHOT\",\"entorno\":\"prd\",\"negocio\":\"barberia-centro\",\"paso\":\"canje\","
                        + "\"resultado\":\"ok\",\"registrado\":true,\"codigo_error_meta\":null,\"latencia_ms\":2840}");
    }
}
