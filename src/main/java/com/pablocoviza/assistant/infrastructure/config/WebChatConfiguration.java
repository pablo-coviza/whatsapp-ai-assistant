package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.port.in.AnswerWebChatUseCase;
import com.pablocoviza.assistant.application.port.in.TranscribeWebChatAudioUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.service.AiProviderChain;
import com.pablocoviza.assistant.application.service.CostCalculator;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.WebChatAudioService;
import com.pablocoviza.assistant.application.service.WebChatService;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.WebChatAudioSettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.driving.web.AnyWebChatEnabled;
import com.pablocoviza.assistant.driving.web.WebChatRouting;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Los chats de la web (assistant.web-chats), solo si hay alguno encendido. Si a uno encendido le falta algo (las webs
 * que lo pueden llamar, por ejemplo), si su id no vale, si es un negocio de WhatsApp y trae su propia ficha o su
 * presupuesto, o si assistant.default-web-chat no es ningún chat, la app no arranca. Los apagados no se miran.
 */
@Configuration
@Conditional(AnyWebChatEnabled.class)
public class WebChatConfiguration {

    /**
     * Un origen como lo manda el navegador: https, el dominio en minúsculas, sin ruta y como mucho un «*.» delante
     * (las vistas previas de Cloudflare Pages). Nunca «*» a secas: cualquier web podría gastar el cupo del chat.
     */
    private static final Pattern ORIGIN = Pattern.compile("https://(\\*\\.)?[a-z0-9]([a-z0-9-]*[a-z0-9])?"
            + "(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+(:[0-9]{1,5})?");

    static List<WebChatSettings> chats(AssistantProperties properties, QuotaLimits limits) {
        List<WebChatSettings> chats = new ArrayList<>();
        enabled(properties).forEach((id, chat) -> chats.add(settings(id, chat, properties, limits)));
        String defaultChat = properties.defaultWebChat();
        if (defaultChat != null && !defaultChat.isBlank()
                && (properties.webChats() == null || !properties.webChats().containsKey(defaultChat))) {
            throw new IllegalStateException("assistant.default-web-chat no es ningún chat de assistant.web-chats");
        }
        return chats;
    }

    /**
     * Un chat encendido, listo para contestar. Si su id es el de un negocio de WhatsApp, es ese negocio (decidido por
     * Pablo el 26/10/2026, docs/pendientes.md): su nombre, su ficha y su presupuesto salen de él, en un solo sitio, y
     * si el chat trae los suyos la app no arranca. Si no, los lleva el chat. A la ficha se le añaden las normas de
     * assistant.web-chat-template, y lo que el chat no lleve sale de allí; los de ownRules (el de Pablo), como antes.
     */
    static WebChatSettings settings(String id, AssistantProperties.WebChatConfig c, AssistantProperties properties,
            QuotaLimits limits) {
        String where = "assistant.web-chats." + id;
        if (!WebChatSettings.validId(id)) {
            throw new IllegalStateException(where + ": el id solo lleva minúsculas, cifras y guiones (de 2 a 40)");
        }
        if (c.allowedOrigins() == null || c.allowedOrigins().isEmpty()) {
            throw new IllegalStateException(where + " está encendido: falta allowed-origins");
        }
        for (String origin : c.allowedOrigins()) {
            if (origin == null || !ORIGIN.matcher(origin).matches()) {
                throw new IllegalStateException(where + ": allowed-origins solo admite webs https://dominio, sin ruta");
            }
        }
        AssistantProperties.WebChatTemplate template = properties.webChatTemplate();
        boolean ownRules = template != null && template.ownRules() != null && template.ownRules().contains(id);
        if (!ownRules && template == null) {
            throw new IllegalStateException(where + ": falta assistant.web-chat-template (chat-web-plantilla.yml)");
        }
        AssistantProperties.BusinessConfig business = properties.businesses().stream()
                .filter(b -> b.id().equals(id)).findFirst().orElse(null);
        String name;
        String instructions;
        BigDecimal budget;
        if (business != null) {
            if (ownRules) {
                throw new IllegalStateException(where + ": un chat con sus normas en su ficha no puede ser un negocio"
                        + " de WhatsApp");
            }
            if (c.name() != null || c.instructions() != null || c.monthlyBudgetEur() != null) {
                throw new IllegalStateException(where + " es el negocio de WhatsApp " + id + ": su nombre, su ficha"
                        + " y su presupuesto salen de ese negocio. Quita name, instructions y monthly-budget-eur del chat.");
            }
            name = business.name();
            instructions = business.instructions();
            budget = limits.monthlyBudgetEur();
        } else {
            name = c.name();
            instructions = c.instructions();
            budget = c.monthlyBudgetEur() == null ? limits.monthlyBudgetEur() : c.monthlyBudgetEur();
        }
        requireText(name, "name", id);
        requireText(instructions, "instructions", id);
        if (!ownRules) {
            instructions = instructions.strip() + "\n\n" + template.rules().strip().replace("{negocio}", name);
            if (instructions.length() > template.maxInstructionsChars()) {
                throw new IllegalStateException(where + ": la ficha y las normas de la web miden " + instructions.length()
                        + " caracteres, más de los " + template.maxInstructionsChars() + " de max-instructions-chars");
            }
        }
        QuotaLimits quotas = new QuotaLimits(
                or(c.maxMessagesPerConversationPerDay(),
                        ownRules ? limits.maxMessagesPerContactPerDay() : template.maxMessagesPerConversationPerDay()),
                budget, limits.alertPercent(), limits.hardCutPercent());
        return new WebChatSettings(new BusinessId(id), name, instructions,
                c.fallbackReply() != null || ownRules ? c.fallbackReply() : template.fallbackReply().replace("{negocio}", name),
                c.limitReply() != null || ownRules ? c.limitReply() : template.limitReply().replace("{negocio}", name),
                or(c.maxOutputTokens(), ownRules ? properties.reply().maxOutputTokens() : template.maxOutputTokens()),
                or(c.maxMessageChars(), ownRules ? 0 : template.maxMessageChars()),
                or(c.maxHistoryTurns(), ownRules ? 0 : template.maxHistoryTurns()),
                or(c.maxHistoryTurnChars(), ownRules ? 0 : template.maxHistoryTurnChars()),
                or(c.maxMessagesPerIpPerDay(), ownRules ? 0 : template.maxMessagesPerIpPerDay()),
                or(c.maxMessagesPerDay(), ownRules ? 0 : template.maxMessagesPerDay()),
                quotas, business != null, business == null ? null : business.ownerEmail(),
                business == null ? null : business.country(),
                business == null ? null : MetaPayer.parse(business.metaPayer()), c.stripOpeningExclamation());
    }

    /** Lo del chat; sin él, el valor por defecto (0 en un chat de ownRules: lo rechaza WebChatSettings). */
    private static int or(Integer value, int fallback) {
        return value == null ? fallback : value;
    }

    private static void requireText(String value, String field, String id) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Falta " + field + " en el chat de la web " + id);
        }
    }

    @Bean
    AnswerWebChatUseCase answerWebChatUseCase(AssistantProperties properties, QuotaLimits limits,
            Pseudonymizer pseudonymizer, UsageRepository usage, AiProviderChain chain, CostCalculator costs,
            BusinessNotifier businessNotifier, OperatorNotifier operatorNotifier, Clock clock,
            AttentionTelemetry telemetry) {
        AssistantProperties.Reply r = properties.reply();
        return new WebChatService(chats(properties, limits), pseudonymizer, usage, chain, costs, businessNotifier,
                operatorNotifier,
                new ReplySettings(r.maxOutputTokens(), r.shortMaxOutputTokens(), r.unsupportedTypeReply(), r.window(),
                        r.aiNotice(), r.delayApology(), r.delayApologyAfter()),
                clock, telemetry);
    }

    /**
     * El micrófono de los chats que lo llevan encendido (audio.enabled), cada uno con sus topes y sus idiomas. Sin
     * ninguno, el caso de uso existe y no conoce ningún chat: la ruta /web/chat-audio contesta 404.
     */
    @Bean
    TranscribeWebChatAudioUseCase transcribeWebChatAudioUseCase(AssistantProperties properties, QuotaLimits limits,
            Pseudonymizer pseudonymizer, UsageRepository usage, CostCalculator costs, BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier, Clock clock, AttentionTelemetry telemetry,
            ObjectProvider<GoogleAccessTokens> tokens) {
        List<WebChatAudioService.AudioChat> chats = new ArrayList<>();
        audioEnabled(properties).forEach((id, chat) -> {
            // El gasto de transcripción se suma al de voz del mes de ese id. Si el chat es además un negocio de WhatsApp,
            // sus notas de voz y los audios de su web compartirían contador con topes distintos: hasta que haga falta,
            // el micrófono es solo para los chats que no son un negocio de WhatsApp (el de Pablo).
            if (properties.businesses().stream().anyMatch(b -> b.id().equals(id))) {
                throw new IllegalStateException("assistant.web-chats." + id + ".audio está encendido y " + id
                        + " es un negocio de WhatsApp: el micrófono de la web aún no vale para esos chats");
            }
            WebChatSettings settings = settings(id, chat, properties, limits);
            WebChatAudioSettings audio = audioSettings(id, chat.audio(), settings);
            chats.add(new WebChatAudioService.AudioChat(settings, audio, AssistantConfiguration.chirp(
                    properties, audio.languages(), tokens, clock, "assistant.web-chats." + id + ".audio")));
        });
        return new WebChatAudioService(chats, pseudonymizer, usage, costs, businessNotifier, operatorNotifier,
                telemetry, clock);
    }

    /** Lo del chat; lo que falte, lo decidido por Pablo el 12/12/2026 (WebChatAudioSettings). */
    static WebChatAudioSettings audioSettings(String id, AssistantProperties.WebChatAudioConfig c,
            WebChatSettings chat) {
        try {
            return new WebChatAudioSettings(new BusinessId(id),
                    c.maxSeconds() == null ? WebChatAudioSettings.DEFAULT_MAX_DURATION : Duration.ofSeconds(c.maxSeconds()),
                    or(c.maxBytes(), WebChatAudioSettings.DEFAULT_MAX_BYTES),
                    or(c.maxPerConversationPerDay(), WebChatAudioSettings.DEFAULT_MAX_PER_CONVERSATION_PER_DAY),
                    or(c.maxPerIpPerDay(), WebChatAudioSettings.DEFAULT_MAX_PER_IP_PER_DAY),
                    or(c.maxPerDay(), WebChatAudioSettings.DEFAULT_MAX_PER_DAY),
                    c.monthlyBudgetEur() == null ? WebChatAudioSettings.DEFAULT_MONTHLY_BUDGET_EUR : c.monthlyBudgetEur(),
                    WebChatAudioSettings.DEFAULT_ALERT_PERCENT,
                    c.languages() == null || c.languages().isEmpty() ? WebChatAudioSettings.DEFAULT_LANGUAGES : c.languages(),
                    chat.maxMessageChars());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.web-chats." + id + ".audio no vale: " + e.getMessage());
        }
    }

    @Bean
    WebChatRouting webChatRouting(AssistantProperties properties) {
        String defaultChat = properties.defaultWebChat();
        return new WebChatRouting(defaultChat == null || defaultChat.isBlank() ? null : defaultChat);
    }

    /**
     * CORS solo para las rutas de los chats encendidos, cada una con sus webs: lo de un chat no abre otro. /web/chat,
     * sin id, con las del chat de assistant.default-web-chat. El resto de rutas no lo lleva. Patrones, para las vistas
     * previas de Cloudflare Pages («https://*.pablocoviza-com.pages.dev»). Recibe los chats ya validados, para
     * que un chat sin webs pare el arranque con su mensaje y no aquí.
     */
    @Bean
    WebMvcConfigurer webChatCors(AssistantProperties properties, AnswerWebChatUseCase validated) {
        Map<String, AssistantProperties.WebChatConfig> chats = enabled(properties);
        return new WebMvcConfigurer() {
            @Override
            public void addCorsMappings(CorsRegistry registry) {
                chats.forEach((id, chat) -> allow(registry, "/web/chat/" + id, chat.allowedOrigins()));
                AssistantProperties.WebChatConfig defaultChat = chats.get(properties.defaultWebChat());
                if (defaultChat != null) {
                    allow(registry, "/web/chat", defaultChat.allowedOrigins());
                }
                // El micrófono, solo en los chats que lo llevan encendido y con las mismas webs que su chat.
                Map<String, AssistantProperties.WebChatConfig> audio = audioEnabled(properties);
                audio.forEach((id, chat) -> allow(registry, "/web/chat-audio/" + id, chat.allowedOrigins()));
                AssistantProperties.WebChatConfig defaultAudio = audio.get(properties.defaultWebChat());
                if (defaultAudio != null) {
                    allow(registry, "/web/chat-audio", defaultAudio.allowedOrigins());
                }
            }
        };
    }

    private static void allow(CorsRegistry registry, String path, List<String> origins) {
        registry.addMapping(path)
                .allowedOriginPatterns(origins.toArray(String[]::new))
                .allowedMethods("POST")
                .allowedHeaders("Content-Type")
                .allowCredentials(false)
                .maxAge(3600);
    }

    /** Los chats encendidos que además llevan el micrófono encendido. */
    private static Map<String, AssistantProperties.WebChatConfig> audioEnabled(AssistantProperties properties) {
        Map<String, AssistantProperties.WebChatConfig> audio = new TreeMap<>();
        enabled(properties).forEach((id, chat) -> {
            if (chat.audio() != null && chat.audio().enabled()) {
                audio.put(id, chat);
            }
        });
        return audio;
    }

    /** Los encendidos, por id y en orden: el de los avisos y los logs no depende del orden de los ficheros. */
    private static Map<String, AssistantProperties.WebChatConfig> enabled(AssistantProperties properties) {
        Map<String, AssistantProperties.WebChatConfig> enabled = new TreeMap<>();
        if (properties.webChats() != null) {
            properties.webChats().forEach((id, chat) -> {
                if (chat != null && chat.enabled()) {
                    enabled.put(id, chat);
                }
            });
        }
        return enabled;
    }
}
