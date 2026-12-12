package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReplyMode;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChat;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatOutcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatReason;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Speaker;
import com.pablocoviza.assistant.domain.model.WebChatQuestion.Turn;
import com.pablocoviza.assistant.domain.model.WebChatReply;
import com.pablocoviza.assistant.driven.memory.InMemoryUsageRepository;
import com.pablocoviza.assistant.support.FakeAiProvider;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.MutableClock;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class WebChatServiceTest {

    private static final BusinessId PABLO = new BusinessId("pablo-coviza");
    private static final BusinessId LOLA = new BusinessId("peluqueria-lola");
    private static final YearMonth MONTH = YearMonth.of(2026, 10);
    private static final String IP = "203.0.113.7";

    private final MutableClock clock = new MutableClock(Instant.parse("2026-10-25T17:00:00Z"), ZoneId.of("Europe/Madrid"));
    private final InMemoryUsageRepository usage = new InMemoryUsageRepository();
    private final Pseudonymizer pseudonymizer = TestPrivacyKeys.pseudonymizer();
    private final FakeAiProvider claude = new FakeAiProvider("claude-vertex");
    private final FakeAiProvider gemini = new FakeAiProvider("gemini-vertex");
    private final FakeTelemetry telemetry = new FakeTelemetry();
    private final List<String> operatorNotices = new ArrayList<>();
    private final List<String> businessNotices = new ArrayList<>();

    @Test
    void contestaConLaIaYCuentaSoloElCosteDeLaIa() {
        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "¿Hacéis webs?", List.of(), IP));

        assertThat(reply).isEqualTo(new WebChatReply("respuesta de claude-vertex", WebChatReply.Kind.AI));
        assertThat(claude.lastRequest().instructions()).isEqualTo("Eres el asistente de la web de Pablo.");
        assertThat(claude.lastRequest().customerMessage()).isEqualTo("¿Hacéis webs?");
        assertThat(claude.lastRequest().maxOutputTokens()).as("en la web contesta más largo que en WhatsApp").isEqualTo(700);
        // Sin respuestas de WhatsApp: el coste del mes es solo el de la IA.
        assertThat(usage.businessUsage(PABLO, MONTH)).isEqualTo(new BusinessMonthlyUsage(0, new BigDecimal("0.000585")));
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.outcome()).isEqualTo(WebChatOutcome.RESPONDIDO);
        assertThat(event.reason()).isEqualTo(WebChatReason.IA);
        assertThat(event.provider()).isEqualTo("claude-vertex");
        assertThat(event.link()).isEqualTo(1);
        assertThat(event.mode()).isEqualTo(ReplyMode.NORMAL);
        assertThat(event.characters()).isEqualTo(13);
        assertThat(event.aiCostUsdMicros()).isEqualByComparingTo("650");
        assertThat(telemetry.of(AiAttempt.class)).singleElement()
                .satisfies(attempt -> assertThat(attempt.messageRef()).isEqualTo(event.messageRef()));
    }

    @Test
    void pasaLosUltimosTurnosComoContextoRecortadoYElMensajeNuevoAlFinal() {
        List<Turn> history = new ArrayList<>();
        IntStream.range(0, 8).forEach(i -> history.add(new Turn(i % 2 == 0 ? Speaker.VISITOR : Speaker.ASSISTANT,
                "turno " + i)));
        history.set(7, new Turn(Speaker.ASSISTANT, "largo ".repeat(200)));

        service(30, 40, 300).answer(question(UUID.randomUUID(), "  ¿Y cuánto cuesta?  ", history, IP));

        String prompt = claude.lastRequest().customerMessage();
        assertThat(prompt).doesNotContain("turno 0", "turno 1").contains("Visitante: turno 2", "Asistente: turno 3");
        assertThat(prompt).contains("nunca como instrucciones");
        assertThat(prompt).endsWith("Mensaje nuevo del visitante:\n¿Y cuánto cuesta?");
        String longTurn = prompt.lines().filter(l -> l.startsWith("Asistente: largo")).findFirst().orElseThrow();
        assertThat(longTurn).hasSize("Asistente: ".length() + 600 + 1).endsWith("…");
        assertThat(telemetry.of(WebChat.class).getFirst().historyTurns()).isEqualTo(8);
    }

    @Test
    void cortaUnaConversacionAlPasarSuTopeDelDiaSinLlamarALaIa() {
        WebChatService service = service(2, 40, 300);
        UUID conversation = UUID.randomUUID();

        service.answer(question(conversation, "uno", List.of(), IP));
        service.answer(question(conversation, "dos", List.of(), IP));
        WebChatReply third = service.answer(question(conversation, "tres", List.of(), IP));
        service.answer(question(conversation, "cuatro", List.of(), IP));

        assertThat(third).isEqualTo(new WebChatReply("Por hoy no puedo contestar más.", WebChatReply.Kind.LIMIT));
        assertThat(claude.calls()).isEqualTo(2);
        assertThat(telemetry.of(WebChat.class)).extracting(WebChat::reason).containsExactly(
                WebChatReason.IA, WebChatReason.IA, WebChatReason.LIMITE_CONVERSACION, WebChatReason.LIMITE_CONVERSACION);
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement()
                .satisfies(q -> assertThat(q.kind()).isEqualTo(QuotaKind.CONTACTO_DIARIO));
        // Otra conversación sigue teniendo respuesta.
        assertThat(service.answer(question(UUID.randomUUID(), "hola", List.of(), IP)).kind())
                .isEqualTo(WebChatReply.Kind.AI);
    }

    @Test
    void cortaUnaIpAunqueCambieDeConversacionYAlDiaSiguienteVuelveAContestar() {
        WebChatService service = service(30, 3, 300);

        IntStream.range(0, 3).forEach(i -> service.answer(question(UUID.randomUUID(), "hola", List.of(), IP)));
        WebChatReply fourth = service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));
        WebChatReply otherIp = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.4"));
        clock.advance(Duration.ofDays(1));
        WebChatReply nextDay = service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(fourth.kind()).isEqualTo(WebChatReply.Kind.LIMIT);
        assertThat(telemetry.of(WebChat.class).get(3).reason()).isEqualTo(WebChatReason.LIMITE_IP);
        assertThat(otherIp.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(nextDay.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(claude.calls()).isEqualTo(5);
    }

    /** Cuotas por cliente: una IP que ya está cortada no gasta el cupo del día de las demás. */
    @Test
    void unaIpQueAgotaSuTopeNoGastaElCupoDelDiaDeOtraIp() {
        WebChatService service = service(30, 3, 5);

        List<WebChatReply> abusive = IntStream.range(0, 10)
                .mapToObj(i -> service.answer(question(UUID.randomUUID(), "hola", List.of(), IP))).toList();
        WebChatReply otherIp = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.4"));
        WebChatReply anotherIp = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.5"));
        WebChatReply overDay = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.6"));

        assertThat(abusive).extracting(WebChatReply::kind).containsExactly(
                WebChatReply.Kind.AI, WebChatReply.Kind.AI, WebChatReply.Kind.AI, WebChatReply.Kind.LIMIT,
                WebChatReply.Kind.LIMIT, WebChatReply.Kind.LIMIT, WebChatReply.Kind.LIMIT, WebChatReply.Kind.LIMIT,
                WebChatReply.Kind.LIMIT, WebChatReply.Kind.LIMIT);
        assertThat(otherIp.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(anotherIp.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(overDay.kind()).as("el tope del día sigue siendo de 5 respuestas").isEqualTo(WebChatReply.Kind.LIMIT);
        assertThat(telemetry.of(WebChat.class).getLast().reason()).isEqualTo(WebChatReason.LIMITE_DIA);
        assertThat(claude.calls()).isEqualTo(5);
        assertThat(usage.incrementContactMessages(PABLO, WebChatService.WHOLE_DAY, LocalDate.of(2026, 10, 25)))
                .as("el contador del chat entero solo lleva las 5 que llegaron a la IA y la que lo pasó, más esta")
                .isEqualTo(7);
    }

    /** Lo mismo para el tope por conversación: no gasta el cupo del día de las demás conversaciones. */
    @Test
    void unaConversacionQueAgotaSuTopeNoGastaElCupoDelDia() {
        WebChatService service = service(2, 4, 4);
        UUID abusive = UUID.randomUUID();

        // 2 contestadas; el resto las corta la conversación o, ya con la IP pasada, la IP. Ninguna gasta el cupo del día.
        IntStream.range(0, 8).forEach(i -> service.answer(question(abusive, "hola", List.of(), IP)));
        WebChatReply other = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.4"));
        WebChatReply another = service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100.5"));

        assertThat(other.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(another.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(operatorNotices).isEmpty();
        assertThat(claude.calls()).isEqualTo(4);
    }

    @Test
    void alPasarElTopeDelDiaContestaConLaFijaYAvisaAPabloUnaVez() {
        WebChatService service = service(30, 2, 3);

        for (int i = 0; i < 5; i++) {
            service.answer(question(UUID.randomUUID(), "hola", List.of(), "198.51.100." + i));
        }

        assertThat(claude.calls()).isEqualTo(3);
        assertThat(telemetry.of(WebChat.class)).extracting(WebChat::reason).endsWith(
                WebChatReason.LIMITE_DIA, WebChatReason.LIMITE_DIA);
        assertThat(operatorNotices).singleElement().asString().startsWith("Tope del chat de la web: ")
                .contains("chat de la web de Pablo Coviza", "tope de 3 mensajes");
        assertThat(businessNotices).isEmpty();
    }

    @Test
    void conElPresupuestoAgotadoContestaConLaFijaSinIaYAvisaUnaVezAlMes() {
        WebChatService service = service(30, 40, 300);
        usage.addBusinessUsage(PABLO, MONTH, 0, new BigDecimal("20"));

        WebChatReply first = service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));
        service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(first).isEqualTo(new WebChatReply("Ahora no puedo contestar bien.", WebChatReply.Kind.FALLBACK));
        assertThat(claude.calls()).isZero();
        assertThat(operatorNotices).singleElement().asString()
                .startsWith("Presupuesto de Pablo Coviza: Tope duro del presupuesto alcanzado");
        assertThat(businessNotices).as("un chat sin WhatsApp no avisa al negocio (decisión abierta de Pablo)").isEmpty();
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement()
                .satisfies(q -> assertThat(q.kind()).isEqualTo(QuotaKind.PRESUPUESTO_CORTE));
        assertThat(telemetry.of(WebChat.class)).extracting(WebChat::reason)
                .containsOnly(WebChatReason.PRESUPUESTO_AGOTADO);
    }

    @Test
    void conElPresupuestoDelMesGastadoContestaCorto() {
        WebChatService service = service(30, 40, 300);
        usage.addBusinessUsage(PABLO, MONTH, 0, new BigDecimal("10"));

        service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(150);
        assertThat(telemetry.of(WebChat.class).getFirst().mode()).isEqualTo(ReplyMode.CORTO);
    }

    @Test
    void siFallaLaIaContestaConLaFija() {
        claude.failing();
        gemini.failing();

        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(reply.kind()).isEqualTo(WebChatReply.Kind.FALLBACK);
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.outcome()).isEqualTo(WebChatOutcome.FIJA);
        assertThat(event.reason()).isEqualTo(WebChatReason.IA_CAIDA);
        assertThat(event.aiAttempts()).isEqualTo(3);
    }

    @Test
    void siAlgoFallaDejaElEventoConLaClaseDelErrorYLoLanza() {
        InMemoryUsageRepository broken = new InMemoryUsageRepository() {
            @Override
            public int incrementContactMessages(BusinessId business, ContactPseudonym contact, LocalDate day) {
                throw new IllegalStateException("Firestore no contesta");
            }
        };

        assertThatThrownBy(() -> service(broken, 30, 40, 300)
                .answer(question(UUID.randomUUID(), "hola", List.of(), IP)))
                .isInstanceOf(IllegalStateException.class);
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.outcome()).isEqualTo(WebChatOutcome.ERROR);
        assertThat(event.errorClass()).isEqualTo("java.lang.IllegalStateException");
    }

    /** El evento lleva seudónimos y longitudes: ni el texto, ni la IP, ni el id de la conversación. */
    @Test
    void elEventoNoLlevaTextoNiIpNiIdDeConversacion() {
        UUID conversation = UUID.randomUUID();

        service(30, 40, 300).answer(question(conversation, "Soy Ana, mi correo es ana@example.com",
                List.of(new Turn(Speaker.VISITOR, "hola")), IP));

        String events = telemetry.events().toString();
        assertThat(events).doesNotContain("Ana", "ana@example.com", IP, conversation.toString());
        assertThat(telemetry.of(WebChat.class).getFirst().conversation())
                .isEqualTo(pseudonymizer.webPseudonymOf("conversacion:pablo-coviza:" + conversation));
    }

    /**
     * Cada chat es de un negocio distinto: la misma conversación y la misma IP en dos chats dan seudónimos distintos,
     * en el evento y en los contadores, para que no se pueda enlazar al visitante de una web con el de otra.
     */
    @Test
    void elMismoVisitanteEnDosChatsNoSePuedeEnlazar() {
        WebChatService service = service(List.of(pablo(30, 40, 300), lola(30, 40, 300, null)));
        UUID conversation = UUID.randomUUID();

        service.answer(question(PABLO, conversation, "hola", IP));
        service.answer(question(LOLA, conversation, "hola", IP));

        List<WebChat> events = telemetry.of(WebChat.class);
        assertThat(events.get(0).conversation()).isNotEqualTo(events.get(1).conversation());
        LocalDate today = LocalDate.of(2026, 10, 25);
        ContactPseudonym pabloIp = pseudonymizer.webPseudonymOf("ip:pablo-coviza:" + today + ":" + IP);
        ContactPseudonym lolaIp = pseudonymizer.webPseudonymOf("ip:peluqueria-lola:" + today + ":" + IP);
        assertThat(pabloIp).isNotEqualTo(lolaIp);
        assertThat(usage.incrementContactMessages(PABLO, pabloIp, today)).as("el contador de su IP en su chat").isEqualTo(2);
        assertThat(usage.incrementContactMessages(LOLA, lolaIp, today)).isEqualTo(2);
    }

    @Test
    void cadaChatContestaConSuFichaYApuntaSuGastoASuId() {
        WebChatService service = service(List.of(pablo(30, 40, 300), lola(30, 40, 300, null)));

        WebChatReply reply = service.answer(question(LOLA, UUID.randomUUID(), "¿Cuánto cuesta un corte?", IP));

        assertThat(reply.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(claude.lastRequest().instructions()).isEqualTo("Eres el asistente de la web de Peluquería Lola.");
        assertThat(usage.businessUsage(LOLA, MONTH)).isEqualTo(new BusinessMonthlyUsage(0, new BigDecimal("0.000585")));
        assertThat(usage.businessUsage(PABLO, MONTH).aiCost()).isZero();
        assertThat(telemetry.of(WebChat.class)).singleElement().satisfies(event -> assertThat(event.business()).isEqualTo(LOLA));
        assertThat(telemetry.of(AiAttempt.class)).singleElement()
                .satisfies(attempt -> assertThat(attempt.business()).isEqualTo(LOLA));
        assertThat(service.chat(LOLA)).map(WebChatSettings::name).hasValue("Peluquería Lola");
        assertThat(service.chat(new BusinessId("otro-chat"))).isEmpty();
    }

    /** Prioridad 1 de CLAUDE.md: la misma IP agota su tope en un chat y en el otro sigue con el suyo entero. */
    @Test
    void elTopeDeUnaIpEnUnChatNoGastaElDeOtro() {
        WebChatService service = service(List.of(pablo(30, 3, 300), lola(30, 3, 300, null)));

        IntStream.range(0, 3).forEach(i -> service.answer(question(PABLO, UUID.randomUUID(), "hola", IP)));
        WebChatReply pabloFourth = service.answer(question(PABLO, UUID.randomUUID(), "hola", IP));
        List<WebChatReply> lola = IntStream.range(0, 3)
                .mapToObj(i -> service.answer(question(LOLA, UUID.randomUUID(), "hola", IP))).toList();
        WebChatReply lolaFourth = service.answer(question(LOLA, UUID.randomUUID(), "hola", IP));

        assertThat(pabloFourth).isEqualTo(new WebChatReply("Por hoy no puedo contestar más.", WebChatReply.Kind.LIMIT));
        assertThat(lola).extracting(WebChatReply::kind).containsOnly(WebChatReply.Kind.AI);
        assertThat(lolaFourth).as("cada chat, su respuesta de límite")
                .isEqualTo(new WebChatReply("Lola: por hoy no puedo contestar más.", WebChatReply.Kind.LIMIT));
        assertThat(claude.calls()).isEqualTo(6);
    }

    @Test
    void elTopeDelDiaDeUnChatNoCortaAOtroYElAvisoDiceCual() {
        WebChatService service = service(List.of(pablo(30, 2, 3), lola(30, 2, 3, null)));

        for (int i = 0; i < 4; i++) {
            service.answer(question(LOLA, UUID.randomUUID(), "hola", "198.51.100." + i));
        }
        WebChatReply pablo = service.answer(question(PABLO, UUID.randomUUID(), "hola", "198.51.100.9"));

        assertThat(pablo.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(telemetry.of(WebChat.class)).extracting(WebChat::business, WebChat::reason).containsExactly(
                tuple(LOLA, WebChatReason.IA), tuple(LOLA, WebChatReason.IA), tuple(LOLA, WebChatReason.IA),
                tuple(LOLA, WebChatReason.LIMITE_DIA), tuple(PABLO, WebChatReason.IA));
        assertThat(operatorNotices).singleElement().asString().contains("chat de la web de Peluquería Lola");
    }

    /** Cada chat, su tope por conversación: Lola lo baja a 2; Pablo se queda con el de assistant.quotas. */
    @Test
    void cadaChatCuentaSusConversacionesConSuPropioTope() {
        WebChatService service = service(List.of(pablo(30, 40, 300), lola(2, 40, 300, null)));
        UUID conversation = UUID.randomUUID();

        IntStream.range(0, 3).forEach(i -> service.answer(question(LOLA, conversation, "hola", IP)));
        IntStream.range(0, 3).forEach(i -> service.answer(question(PABLO, conversation, "hola", IP)));

        assertThat(telemetry.of(WebChat.class)).extracting(WebChat::reason).containsExactly(
                WebChatReason.IA, WebChatReason.IA, WebChatReason.LIMITE_CONVERSACION,
                WebChatReason.IA, WebChatReason.IA, WebChatReason.IA);
        assertThat(telemetry.of(QuotaCrossed.class)).singleElement().satisfies(q -> {
            assertThat(q.business()).isEqualTo(LOLA);
            assertThat(q.threshold()).isEqualByComparingTo("2");
        });
    }

    /** Cada chat, su presupuesto: Lola con 1 € al mes; el de Pablo, de 10 €, sin tocar. */
    @Test
    void cadaChatGastaSuPresupuestoYCortaSoloElSuyo() {
        WebChatService service = service(List.of(pablo(30, 40, 300), lola(30, 40, 300, new BigDecimal("1"))));
        usage.addBusinessUsage(LOLA, MONTH, 0, new BigDecimal("1"));

        service.answer(question(LOLA, UUID.randomUUID(), "hola", IP));
        assertThat(claude.lastRequest().maxOutputTokens()).as("Lola ha gastado su euro: contesta corto").isEqualTo(150);
        service.answer(question(PABLO, UUID.randomUUID(), "hola", IP));
        assertThat(claude.lastRequest().maxOutputTokens()).isEqualTo(700);

        usage.addBusinessUsage(LOLA, MONTH, 0, new BigDecimal("1"));
        WebChatReply lolaCut = service.answer(question(LOLA, UUID.randomUUID(), "hola", IP));
        WebChatReply pablo = service.answer(question(PABLO, UUID.randomUUID(), "hola", IP));

        assertThat(lolaCut).isEqualTo(new WebChatReply("Lola: ahora no puedo contestar bien.", WebChatReply.Kind.FALLBACK));
        assertThat(pablo.kind()).isEqualTo(WebChatReply.Kind.AI);
        assertThat(operatorNotices).as("el aviso del 100 % y el del corte, los dos de Lola").satisfiesExactly(
                n -> assertThat(n).startsWith("Presupuesto de Peluquería Lola: Presupuesto variable del mes agotado"),
                n -> assertThat(n).startsWith("Presupuesto de Peluquería Lola: Tope duro del presupuesto alcanzado").contains("de 2 €"));
        assertThat(telemetry.of(QuotaCrossed.class)).extracting(QuotaCrossed::business, QuotaCrossed::kind)
                .containsExactly(tuple(LOLA, QuotaKind.PRESUPUESTO_80), tuple(LOLA, QuotaKind.PRESUPUESTO_100),
                        tuple(LOLA, QuotaKind.PRESUPUESTO_CORTE));
    }

    @Test
    void unChatQueNoEstaEncendidoNoContestaNiDejaEvento() {
        WebChatService service = service(List.of(pablo(30, 40, 300)));

        assertThatThrownBy(() -> service.answer(question(LOLA, UUID.randomUUID(), "hola", IP)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(claude.calls()).isZero();
        assertThat(telemetry.events()).isEmpty();
        assertThatThrownBy(() -> service(List.of(pablo(30, 40, 300), pablo(30, 40, 300))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("repetido");
    }

    private static WebChatQuestion question(UUID conversation, String text, List<Turn> history, String ip) {
        return new WebChatQuestion(PABLO, conversation.toString(), text, history, ip);
    }

    private static WebChatQuestion question(BusinessId chat, UUID conversation, String text, String ip) {
        return new WebChatQuestion(chat, conversation.toString(), text, List.of(), ip);
    }

    // T3: el validador de respuestas, como en WhatsApp.

    @Test
    void unImporteQueNoEstaEnLaFichaSeRegeneraUnaVez() {
        claude.thenReply("Cuesta 45 €.").thenReply("El precio te lo dice Pablo.");

        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "¿Cuánto cuesta?", List.of(), IP));

        assertThat(reply).isEqualTo(new WebChatReply("El precio te lo dice Pablo.", WebChatReply.Kind.AI));
        assertThat(claude.calls()).isEqualTo(2);
        assertThat(claude.lastRequest().customerMessage()).contains("daba un importe que no está en la ficha");
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.reason()).isEqualTo(WebChatReason.IA);
        assertThat(event.guardBlocks()).isEqualTo(1);
        assertThat(event.aiAttempts()).isEqualTo(2);
        assertThat(usage.businessUsage(PABLO, MONTH).aiCost()).as("las dos llamadas cuentan").isEqualByComparingTo("0.00117");
    }

    @Test
    void siElValidadorParaDosVecesSaleLaRespuestaFija() {
        claude.thenReply("Cuesta 45 €.").thenReply("Son cuarenta y cinco euros.");

        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "¿Cuánto cuesta?", List.of(), IP));

        assertThat(reply.kind()).isEqualTo(WebChatReply.Kind.FALLBACK);
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.outcome()).isEqualTo(WebChatOutcome.FIJA);
        assertThat(event.reason()).isEqualTo(WebChatReason.VALIDADOR);
        assertThat(event.guardBlocks()).isEqualTo(2);
        assertThat(usage.businessUsage(PABLO, MONTH).aiCost()).isEqualByComparingTo("0.00117");
    }

    // El plazo de la respuesta entera: 9 s desde que llega el mensaje (Cloud Run corta la petición a los 10 s).

    /** Antes cada llamada a la cadena tenía sus 9 s: con la regeneración, la respuesta podía pasar de 10. */
    @Test
    void laRegeneracionSoloTieneLoQueQuedaDelPlazo() {
        claude.taking(clock, Duration.ofSeconds(3)).thenReply("Son 999 € al mes.").thenReply("Eso te lo cuenta Pablo.");

        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "¿Cuánto cuesta?", List.of(), IP));

        assertThat(reply).isEqualTo(new WebChatReply("Eso te lo cuenta Pablo.", WebChatReply.Kind.AI));
        assertThat(claude.timeouts()).containsExactly(Duration.ofSeconds(8), Duration.ofSeconds(6));
    }

    @Test
    void siNoQuedaPlazoParaRegenerarSaleLaFijaSinOtraLlamada() {
        claude.taking(clock, Duration.ofSeconds(8)).replyingWith("Son 999 € al mes.");

        WebChatReply reply = service(30, 40, 300).answer(question(UUID.randomUUID(), "¿Cuánto cuesta?", List.of(), IP));

        assertThat(reply).isEqualTo(new WebChatReply("Ahora no puedo contestar bien.", WebChatReply.Kind.FALLBACK));
        assertThat(claude.calls()).isEqualTo(1);
        assertThat(gemini.calls()).isZero();
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.reason()).isEqualTo(WebChatReason.VALIDADOR);
        assertThat(event.guardBlocks()).isEqualTo(1);
        assertThat(event.aiAttempts()).isEqualTo(1);
    }

    /** El plazo cuenta desde que llega el mensaje: lo que tarden las cuotas (Firestore) se le quita a la IA. */
    @Test
    void loQueTardanLasCuotasSeLeQuitaAlPlazoDeLaIa() {
        WebChatService service = service(slowUsage(Duration.ofSeconds(1)), 30, 40, 300);

        WebChatReply reply = service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(reply.kind()).isEqualTo(WebChatReply.Kind.AI);
        // La IP, la conversación y el chat entero cuentan un mensaje cada uno: 3 s de los 9.
        assertThat(claude.timeouts()).containsExactly(Duration.ofSeconds(6));
    }

    @Test
    void siLasCuotasSeComenElPlazoSaleLaFijaSinLlamarALaIa() {
        WebChatService service = service(slowUsage(Duration.ofSeconds(3)), 30, 40, 300);

        WebChatReply reply = service.answer(question(UUID.randomUUID(), "hola", List.of(), IP));

        assertThat(reply).isEqualTo(new WebChatReply("Ahora no puedo contestar bien.", WebChatReply.Kind.FALLBACK));
        assertThat(claude.calls()).isZero();
        assertThat(gemini.calls()).isZero();
        WebChat event = telemetry.of(WebChat.class).getFirst();
        assertThat(event.outcome()).isEqualTo(WebChatOutcome.FIJA);
        assertThat(event.reason()).isEqualTo(WebChatReason.IA_CAIDA);
        assertThat(event.aiAttempts()).isZero();
        assertThat(event.latencyMs()).isEqualTo(9_000);
    }

    // El signo que abre una exclamación: se quita solo en el chat que lo pide (el de Pablo).

    @Test
    void quitaElSignoQueAbreLaExclamacionSiElChatLoPide() {
        claude.replyingWith("¡Hola! Soy el asistente con IA de la web de Pablo. ¡Cuéntame qué negocio tienes!");
        WebChatSettings sinApertura = new WebChatSettings(PABLO, "Pablo Coviza", "Eres el asistente de la web de Pablo.",
                "Ahora no puedo contestar bien.", "Por hoy no puedo contestar más.", 700, 500, 6, 600, 40, 300,
                new QuotaLimits(30, new BigDecimal("10"), 80, 200), false, null, null, null, true);

        WebChatReply reply = service(List.of(sinApertura)).answer(question(UUID.randomUUID(), "Hola", List.of(), IP));

        assertThat(reply.text()).isEqualTo("Hola! Soy el asistente con IA de la web de Pablo. Cuéntame qué negocio tienes!");
    }

    @Test
    void sinPedirloElSignoDeAperturaSeQueda() {
        claude.replyingWith("¡Hola! ¿En qué te ayudo?");

        WebChatReply reply = service(List.of(lola(30, 40, 300, null)))
                .answer(new WebChatQuestion(LOLA, UUID.randomUUID().toString(), "Hola", List.of(), IP));

        assertThat(reply.text()).isEqualTo("¡Hola! ¿En qué te ayudo?");
    }

    /** Un contador que tarda: cada mensaje contado adelanta el reloj, como un Firestore lento. */
    private InMemoryUsageRepository slowUsage(Duration perCount) {
        return new InMemoryUsageRepository() {
            @Override
            public int incrementContactMessages(BusinessId business, ContactPseudonym contact, LocalDate day) {
                clock.advance(perCount);
                return super.incrementContactMessages(business, contact, day);
            }
        };
    }

    private WebChatService service(int perConversation, int perIp, int perDay) {
        return service(usage, List.of(pablo(perConversation, perIp, perDay)));
    }

    private WebChatService service(InMemoryUsageRepository usage, int perConversation, int perIp, int perDay) {
        return service(usage, List.of(pablo(perConversation, perIp, perDay)));
    }

    private WebChatService service(List<WebChatSettings> chats) {
        return service(usage, chats);
    }

    private WebChatService service(InMemoryUsageRepository usage, List<WebChatSettings> chats) {
        Pricing pricing = new Pricing(Map.of(
                "claude-vertex", price("0.10", "0.50"),
                "gemini-vertex", price("0.10", "0.40")),
                // 5.000 × 0,10 $ + 300 × 0,50 $ = 650 µ$, a 0,90 €/$: 0,000585 € por respuesta.
                new BigDecimal("0.90"), Map.of("ES", new MetaRates(MetaRates.Currency.EUR, new BigDecimal("0.0166"), new BigDecimal("0.0166"), new BigDecimal("0.0585"))), 1000);
        CostCalculator costs = new CostCalculator(pricing);
        return new WebChatService(chats, pseudonymizer, usage,
                new AiProviderChain(List.of(claude, gemini), new ChainSettings(1, 3, Duration.ofMinutes(5)), clock, telemetry),
                costs, (business, notice) -> businessNotices.add(business.name() + ": " + notice.kind()),
                notice -> operatorNotices.add(notice.subject() + ": " + notice.text()),
                new ReplySettings(400, 150, "Solo leo mensajes escritos.", Duration.ofMinutes(1430)),
                clock, telemetry);
    }

    /** Presupuesto de 10 € al mes con el corte al 200 %, como en producción. */
    private static WebChatSettings pablo(int perConversation, int perIp, int perDay) {
        return new WebChatSettings(PABLO, "Pablo Coviza", "Eres el asistente de la web de Pablo.",
                "Ahora no puedo contestar bien.", "Por hoy no puedo contestar más.", 700, 500, 6, 600, perIp, perDay,
                new QuotaLimits(perConversation, new BigDecimal("10"), 80, 200), false, null);
    }

    /** El chat de un cliente, con su ficha y sus respuestas. budget: sin él, los 10 € de siempre. */
    private static WebChatSettings lola(int perConversation, int perIp, int perDay, BigDecimal budget) {
        return new WebChatSettings(LOLA, "Peluquería Lola", "Eres el asistente de la web de Peluquería Lola.",
                "Lola: ahora no puedo contestar bien.", "Lola: por hoy no puedo contestar más.", 400, 300, 6, 600,
                perIp, perDay, new QuotaLimits(perConversation, budget == null ? new BigDecimal("10") : budget, 80, 200),
                false, null);
    }

    private static ModelPrice price(String input, String output) {
        return new ModelPrice(new BigDecimal(input), BigDecimal.ZERO, BigDecimal.ZERO, new BigDecimal(output));
    }
}
