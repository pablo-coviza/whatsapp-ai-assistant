package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.AnswerWebChatUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.AiAttempt;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.GuardRule;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaCrossed;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaKind;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.QuotaUnit;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.ReplyMode;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChat;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatOutcome;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.WebChatReason;
import com.pablocoviza.assistant.domain.model.AiRequest;
import com.pablocoviza.assistant.domain.model.AiResponse;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.domain.model.QuotaDecision;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.domain.model.WebChatReply;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Los chats de la web, el de Pablo y el de cada cliente: el mismo asistente (la cadena de modelos, sus cuotas y su
 * gasto) con cada chat como un negocio más, y la respuesta en la misma llamada en lugar de un envío por WhatsApp.
 * Antes de la IA, tres cuotas, en este orden: la de la IP, la de la conversación y la del chat entero en el día,
 * más el presupuesto del mes. El tope del chat entero solo cuenta lo que ha pasado las otras dos: una IP que se
 * pasa de su tope no le gasta el cupo del día a las demás. Todas van por el id del chat, con sus propios límites:
 * lo de un chat nunca gasta el cupo de otro. Nada se guarda del texto: la conversación anterior la manda el
 * navegador y solo se pasa a la IA como contexto. La respuesta pasa por el validador (ReplyGuard) como en WhatsApp:
 * a la segunda que pare, sale la respuesta fija. Nunca registra el texto, la IP ni el id de la conversación.
 */
public class WebChatService implements AnswerWebChatUseCase {

    private static final Logger log = LoggerFactory.getLogger(WebChatService.class);
    /**
     * Cloud Run corta la petición del chat de la web a los 10 s: la última llamada a la IA tiene que haber acabado a
     * los 9 s de llegar el mensaje, contando lo que tardan antes las cuotas y, si el validador para la respuesta, la
     * regeneración (1/12/2026: antes eran 9 s para cada llamada a la cadena, sin contar lo de antes; una respuesta
     * de 9,9 s acabó en un 504). Si no queda plazo, sale la respuesta fija.
     */
    static final Duration ANSWER_DEADLINE = Duration.ofSeconds(9);
    /** Cuenta los mensajes del chat entero en el día, en el mismo contador que los de un contacto. */
    static final ContactPseudonym WHOLE_DAY = new ContactPseudonym("chat-web-total-del-dia");

    private final Map<BusinessId, Chat> chats = new LinkedHashMap<>();
    private final Pseudonymizer pseudonymizer;
    private final UsageRepository usage;
    private final AiProviderChain chain;
    private final CostCalculator costs;
    private final OperatorNotifier operatorNotifier;
    private final BudgetNotices budgetNotices;
    private final ReplySettings replySettings;
    private final Clock clock;
    private final AttentionTelemetry telemetry;

    /** chats: los encendidos, cada uno con un id distinto. */
    public WebChatService(
            List<WebChatSettings> chats,
            Pseudonymizer pseudonymizer,
            UsageRepository usage,
            AiProviderChain chain,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            ReplySettings replySettings,
            Clock clock,
            AttentionTelemetry telemetry) {
        for (WebChatSettings settings : chats) {
            if (this.chats.put(settings.business(), new Chat(settings, costs, usage)) != null) {
                throw new IllegalArgumentException("Chat de la web repetido: " + settings.business().value());
            }
        }
        this.pseudonymizer = pseudonymizer;
        this.usage = usage;
        this.chain = chain;
        this.costs = costs;
        this.operatorNotifier = operatorNotifier;
        this.budgetNotices = new BudgetNotices(usage, costs, businessNotifier, operatorNotifier, telemetry);
        this.replySettings = replySettings;
        this.clock = clock;
        this.telemetry = telemetry;
    }

    @Override
    public Optional<WebChatSettings> chat(BusinessId id) {
        return Optional.ofNullable(chats.get(id)).map(Chat::settings);
    }

    /** Emite exactamente un evento chat_web por mensaje, también si algo falla. */
    @Override
    public WebChatReply answer(WebChatQuestion question) {
        Chat chat = chats.get(question.chat());
        if (chat == null) {
            throw new IllegalArgumentException("No hay ningún chat de la web encendido con ese id");
        }
        Trace trace = new Trace(chat.settings, pseudonymizer.messageRef("chat-web:" + UUID.randomUUID()),
                clock.instant(), question.text().length(), question.history().size());
        try {
            WebChatReply reply = answer(chat, question, trace);
            log.info("Chat de la web {} {}: {} ({})", chat.settings.business().value(), trace.ref,
                    trace.outcome.wire(), trace.reason.wire());
            return reply;
        } catch (RuntimeException e) {
            log.error("Error en el chat de la web {} {}: {}", chat.settings.business().value(), trace.ref,
                    SafeErrors.describe(e));
            trace.fail(e);
            throw e;
        } finally {
            telemetry.record(trace.event(Duration.between(trace.arrivedAt, clock.instant()).toMillis()));
        }
    }

    private WebChatReply answer(Chat chat, WebChatQuestion question, Trace trace) {
        WebChatSettings settings = chat.settings;
        QuotaLimits limits = settings.quotas();
        LocalDate today = LocalDate.now(clock);
        YearMonth month = YearMonth.from(today);
        // Con el id del chat dentro: cada chat es de un negocio distinto, y el mismo visitante en las webs de dos
        // negocios no se puede enlazar por su seudónimo.
        String chatId = settings.business().value();
        trace.conversation = pseudonymizer.webPseudonymOf("conversacion:" + chatId + ":" + question.conversationId());

        // Primero lo que corta a un visitante solo (su IP y su conversación) y, al final, el tope del chat entero: lo
        // que ya se ha cortado antes no gasta el cupo de los demás visitantes ni toca el documento que comparten todos.
        ContactPseudonym ip = pseudonymizer.webPseudonymOf("ip:" + chatId + ":" + today + ":" + question.clientIp());
        if (usage.incrementContactMessages(settings.business(), ip, today) > settings.maxMessagesPerIpPerDay()) {
            return limited(trace, WebChatReason.LIMITE_IP);
        }
        QuotaDecision decision = chat.quotaPolicy.evaluate(chat.business, trace.conversation, today, month);
        if (decision == QuotaDecision.DO_NOT_REPLY) {
            if (usage.markOnce("abuse:%s:%s:%s".formatted(settings.business().value(), trace.conversation.value(), today))) {
                telemetry.record(new QuotaCrossed(settings.business(), trace.conversation, QuotaKind.CONTACTO_DIARIO,
                        BigDecimal.valueOf(limits.maxMessagesPerContactPerDay() + 1L),
                        BigDecimal.valueOf(limits.maxMessagesPerContactPerDay()), QuotaUnit.MENSAJES));
            }
            return limited(trace, WebChatReason.LIMITE_CONVERSACION);
        }
        int dayCount = usage.incrementContactMessages(settings.business(), WHOLE_DAY, today);
        if (dayCount > settings.maxMessagesPerDay()) {
            if (usage.markOnce("chat-web:%s:%s:tope-dia".formatted(settings.business().value(), today))) {
                operatorNotifier.notify(OperatorNotice.webChatBudget("El chat de la web de " + settings.name()
                        + " ha llegado a su tope de " + settings.maxMessagesPerDay()
                        + " mensajes hoy. Hasta mañana contesta con la respuesta fija."));
            }
            return limited(trace, WebChatReason.LIMITE_DIA);
        }
        if (decision == QuotaDecision.CANNED_BUDGET) {
            // El mismo aviso que el de WhatsApp: un negocio con los dos canales lo recibe una vez, lo corte quien lo corte.
            budgetNotices.cut(chat.business, limits, null, month, settings.sharesBusiness());
            return trace.end(WebChatOutcome.FIJA, WebChatReason.PRESUPUESTO_AGOTADO,
                    new WebChatReply(settings.fallbackReply(), WebChatReply.Kind.FALLBACK));
        }
        trace.mode = decision == QuotaDecision.REPLY_SHORT ? ReplyMode.CORTO : ReplyMode.NORMAL;
        int maxTokens = decision == QuotaDecision.REPLY_SHORT
                ? replySettings.shortMaxOutputTokens()
                : settings.maxOutputTokens();

        String prompt = prompt(settings, question);
        Instant limit = trace.arrivedAt.plus(ANSWER_DEADLINE);
        ChainOutcome outcome = chain.generateUntil(new AiRequest(settings.instructions(), prompt, maxTokens), limit);
        recordAttempts(settings, trace, outcome, maxTokens);
        if (outcome.response().isEmpty()) {
            return trace.end(WebChatOutcome.FIJA, WebChatReason.IA_CAIDA,
                    new WebChatReply(settings.fallbackReply(), WebChatReply.Kind.FALLBACK));
        }
        AiResponse ai = outcome.response().get();
        trace.link = outcome.answeringLink();
        trace.provider = ai.provider();
        BigDecimal aiCost = costs.aiCost(ai);
        // El validador, como en WhatsApp: una regeneración con la regla como aviso y, a la segunda, la respuesta fija.
        Optional<ReplyGuard.Rule> broken = guard(trace, ai.text(), chat.allowed);
        if (broken.isPresent()) {
            ChainOutcome retry = chain.generateUntil(new AiRequest(settings.instructions(),
                    ConversationPrompt.regenerate(prompt, broken.get()), maxTokens), limit);
            recordAttempts(settings, trace, retry, maxTokens);
            if (retry.response().isPresent()) {
                ai = retry.response().get();
                aiCost = aiCost.add(costs.aiCost(ai));
                trace.link = retry.answeringLink();
                trace.provider = ai.provider();
            }
            if (retry.response().isEmpty() || guard(trace, ai.text(), chat.allowed).isPresent()) {
                spend(chat, month, aiCost);
                return trace.end(WebChatOutcome.FIJA, WebChatReason.VALIDADOR,
                        new WebChatReply(settings.fallbackReply(), WebChatReply.Kind.FALLBACK));
            }
        }
        spend(chat, month, aiCost);
        String text = settings.stripOpeningExclamation() ? ai.text().replace("¡", "") : ai.text();
        return trace.end(WebChatOutcome.RESPONDIDO, WebChatReason.IA,
                new WebChatReply(text.strip(), WebChatReply.Kind.AI));
    }

    /**
     * Sin respuestas: en la web no hay mensajes de WhatsApp que sumar al coste del mes, solo la IA. Si el chat es un
     * negocio de WhatsApp, es su mismo mes: lo que gasta la web cuenta en su presupuesto.
     */
    private void spend(Chat chat, YearMonth month, BigDecimal aiCost) {
        BusinessMonthlyUsage total = usage.addBusinessUsage(chat.settings.business(), month, 0, aiCost);
        budgetNotices.afterSpend(chat.business, limits(chat), month, costs.pabloMonthCost(chat.business, total));
    }

    private static QuotaLimits limits(Chat chat) {
        return chat.settings.quotas();
    }

    private static Optional<ReplyGuard.Rule> guard(Trace trace, String reply, ReplyGuard.Allowed allowed) {
        Optional<ReplyGuard.Rule> broken = ReplyGuard.check(reply, allowed);
        broken.ifPresent(rule -> {
            trace.guardBlocks++;
            trace.guardRule = GuardRule.valueOf(rule.name());
        });
        return broken;
    }

    private static WebChatReply limited(Trace trace, WebChatReason reason) {
        return trace.end(WebChatOutcome.LIMITE, reason,
                new WebChatReply(trace.settings.limitReply(), WebChatReply.Kind.LIMIT));
    }

    /**
     * El mensaje para la IA: los últimos turnos que manda el navegador, recortados, como contexto que no
     * manda, y el mensaje nuevo. Las instrucciones de la ficha van aparte, como prompt de sistema. Público para el
     * cálculo de lo más que puede gastar la web (WebChatSpendTest).
     */
    public static String prompt(WebChatSettings settings, WebChatQuestion question) {
        return ConversationPrompt.web(question.history(), question.text(), settings.maxHistoryTurns(),
                settings.maxHistoryTurnChars());
    }

    private void recordAttempts(WebChatSettings settings, Trace trace, ChainOutcome outcome, int maxTokens) {
        for (ChainOutcome.Attempt attempt : outcome.attempts()) {
            AiResponse response = attempt.response();
            BigDecimal cost = response == null ? BigDecimal.ZERO : costs.aiCostMicroUsd(response);
            trace.aiAttempts++;
            trace.aiCostUsdMicros = trace.aiCostUsdMicros.add(cost);
            telemetry.record(new AiAttempt(settings.business(), trace.ref, attempt.provider(), attempt.model(),
                    response == null ? null : response.servedModel(), attempt.link(), attempt.attempt(),
                    attempt.result(), response == null ? null : response.stopReason(), attempt.latencyMs(),
                    response == null ? TokenUsage.of(0, 0) : response.usage(), cost, maxTokens,
                    attempt.effort(), attempt.reasoning()));
        }
    }

    /**
     * Un chat encendido. business: para los avisos, que van por negocio; con el correo del negocio si el chat es un
     * negocio de WhatsApp. quotaPolicy: con los límites de este chat.
     */
    private record Chat(WebChatSettings settings, Business business, QuotaPolicy quotaPolicy, ReplyGuard.Allowed allowed) {

        private Chat(WebChatSettings settings, CostCalculator costs, UsageRepository usage) {
            this(settings, new Business(settings.business(), settings.name(), "chat-web", settings.instructions(),
                    settings.fallbackReply(), settings.ownerEmail(), null, null, settings.country(), settings.metaPayer()),
                    new QuotaPolicy(usage, settings.quotas(), costs),
                    ReplyGuard.allowedFrom(settings.instructions(), List.of()));
        }
    }

    /** Lo que se va sabiendo de un mensaje, para el evento chat_web final. */
    private static final class Trace {

        private final WebChatSettings settings;
        private final String ref;
        private final Instant arrivedAt;
        private final int characters;
        private final int historyTurns;
        private ContactPseudonym conversation;
        private WebChatOutcome outcome;
        private WebChatReason reason;
        private Integer link;
        private String provider;
        private ReplyMode mode;
        private int aiAttempts;
        private BigDecimal aiCostUsdMicros = BigDecimal.ZERO;
        private String errorClass;
        private int guardBlocks;
        private GuardRule guardRule;

        private Trace(WebChatSettings settings, String ref, Instant arrivedAt, int characters, int historyTurns) {
            this.settings = settings;
            this.ref = ref;
            this.arrivedAt = arrivedAt;
            this.characters = characters;
            this.historyTurns = historyTurns;
        }

        private WebChatReply end(WebChatOutcome outcome, WebChatReason reason, WebChatReply reply) {
            this.outcome = outcome;
            this.reason = reason;
            return reply;
        }

        private void fail(RuntimeException e) {
            outcome = WebChatOutcome.ERROR;
            reason = WebChatReason.ERROR;
            errorClass = e.getClass().getName();
        }

        private WebChat event(long latencyMs) {
            return new WebChat(settings.business(), conversation, ref, outcome, reason, link, provider, mode,
                    aiAttempts, characters, historyTurns, latencyMs, aiCostUsdMicros, errorClass, guardBlocks,
                    guardRule);
        }
    }
}
