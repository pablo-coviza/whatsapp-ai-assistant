package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.application.port.in.AttendMessageUseCase;
import com.pablocoviza.assistant.application.port.in.RecordAccountUpdateUseCase;
import com.pablocoviza.assistant.application.port.in.RecordBusinessEchoUseCase;
import com.pablocoviza.assistant.application.port.in.RecordDeliveryStatusUseCase;
import com.pablocoviza.assistant.application.port.in.RecordMediaFailureUseCase;
import com.pablocoviza.assistant.application.port.out.AccountDisconnectionRepository;
import com.pablocoviza.assistant.application.port.out.AgendaPort;
import com.pablocoviza.assistant.application.port.out.AiProvider;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.BusinessPauseRepository;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.port.out.ExcludedContactRepository;
import com.pablocoviza.assistant.application.port.out.LearnedAnswerRepository;
import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.application.service.BusinessControls;
import com.pablocoviza.assistant.application.service.panel.LearnedAnswers;
import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.application.port.out.DemoProfileRepository;
import com.pablocoviza.assistant.application.port.out.ConsentRepository;
import com.pablocoviza.assistant.application.port.out.ContactActivityRepository;
import com.pablocoviza.assistant.application.port.out.ContactPauseRepository;
import com.pablocoviza.assistant.application.port.out.ConversationRepository;
import com.pablocoviza.assistant.application.port.out.ContactSaltRepository;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.ProcessedMessageRepository;
import com.pablocoviza.assistant.application.port.out.ProposalRepository;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.port.out.WhatsAppSender;
import com.pablocoviza.assistant.application.service.AccountUpdateService;
import com.pablocoviza.assistant.application.service.AiProviderChain;
import com.pablocoviza.assistant.application.service.AttendMessageService;
import com.pablocoviza.assistant.application.service.BusinessEchoService;
import com.pablocoviza.assistant.application.service.CostCalculator;
import com.pablocoviza.assistant.application.service.DeliveryStatusService;
import com.pablocoviza.assistant.application.service.MediaFailureService;
import com.pablocoviza.assistant.application.service.DemoProfiles;
import com.pablocoviza.assistant.application.service.DemoResolver;
import com.pablocoviza.assistant.application.service.Pseudonymizer;
import com.pablocoviza.assistant.application.service.QuotaPolicy;
import com.pablocoviza.assistant.application.service.TextCipher;
import com.pablocoviza.assistant.application.service.BudgetNotices;
import com.pablocoviza.assistant.application.service.VoiceNoteService;
import com.pablocoviza.assistant.application.service.VoiceQuota;
import com.pablocoviza.assistant.application.service.VoiceSwitch;
import com.pablocoviza.assistant.application.port.out.VoiceSwitchRepository;
import com.pablocoviza.assistant.application.service.booking.BookingService;
import com.pablocoviza.assistant.application.settings.ChainSettings;
import com.pablocoviza.assistant.application.settings.MetaRates;
import com.pablocoviza.assistant.domain.model.MetaPayer;
import java.util.Locale;
import com.pablocoviza.assistant.application.settings.ModelPrice;
import com.pablocoviza.assistant.application.settings.Pricing;
import com.pablocoviza.assistant.application.settings.PrivacyKeys;
import com.pablocoviza.assistant.application.settings.QuotaLimits;
import com.pablocoviza.assistant.application.settings.ConversationSettings;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.application.settings.MediaDownloadSettings;
import com.pablocoviza.assistant.application.settings.ReplySettings;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.OpeningHours;
import com.pablocoviza.assistant.driven.email.ScalewayEmailClient;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.driven.notification.EmailBusinessNotifier;
import com.pablocoviza.assistant.driven.notification.EmailOperatorNotifier;
import com.pablocoviza.assistant.driven.notification.LogBusinessNotifier;
import com.pablocoviza.assistant.driven.notification.LogOperatorNotifier;
import com.pablocoviza.assistant.driven.telemetry.JsonLineTelemetry;
import com.pablocoviza.assistant.driven.gcp.GoogleAccessTokens;
import com.pablocoviza.assistant.driven.speech.ChirpSettings;
import com.pablocoviza.assistant.driven.speech.ChirpTranscriptionAdapter;
import com.pablocoviza.assistant.driven.whatsapp.MetaMediaUrls;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppCloudApiSender;
import com.pablocoviza.assistant.driven.whatsapp.WhatsAppMediaDownloader;
import com.pablocoviza.assistant.driving.whatsapp.AccountUpdateFromWebhookMapper;
import com.pablocoviza.assistant.driving.whatsapp.BusinessEchoFromWebhookMapper;
import com.pablocoviza.assistant.driving.whatsapp.DeliveryStatusFromWebhookMapper;
import com.pablocoviza.assistant.driving.whatsapp.IncomingMessageFromWebhookMapper;
import com.pablocoviza.assistant.driving.whatsapp.WebhookSettings;
import com.pablocoviza.assistant.driving.whatsapp.WebhookSignatureVerifier;
import com.pablocoviza.assistant.infrastructure.logging.MdcPropagatingExecutorService;
import com.pablocoviza.assistant.infrastructure.logging.TraceContextFilter;
import java.net.URI;
import org.springframework.beans.factory.ObjectProvider;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/** Une los puertos con sus adaptadores. Las reglas de negocio no conocen Spring. */
@Configuration
public class AssistantConfiguration {

    private static final Pattern WABA_ID = Pattern.compile("[0-9]{6,20}");

    @Bean
    Clock clock(AssistantProperties properties) {
        return Clock.system(ZoneId.of(properties.zone()));
    }

    /** Un hilo virtual por mensaje, con la traza de la petición que lo trajo. */
    @Bean(destroyMethod = "close")
    ExecutorService attendExecutor() {
        return new MdcPropagatingExecutorService(Executors.newVirtualThreadPerTaskExecutor());
    }

    @Bean
    TraceContextFilter traceContextFilter() {
        return new TraceContextFilter();
    }

    @Bean
    BusinessRepository businessRepository(AssistantProperties properties) {
        List<Business> businesses = properties.businesses().stream()
                .map(b -> businessFrom(b, properties.silenceAfterBusinessReply(), properties.telemetry().environment()))
                .toList();
        return new ConfiguredBusinessRepository(businesses);
    }

    /**
     * Del negocio de una ficha al Business, con todas sus validaciones. Es la misma fábrica para las fichas que cargan al
     * arrancar y para las de las demos por contacto (DemoBusinessFromYaml): lo que vale para una vale para la otra.
     * defaultSilence: el silencio global, para la ficha que no trae el suyo. environment: dev, stg o prd, para saber si la
     * agenda de pruebas puede arrancar.
     */
    static Business businessFrom(AssistantProperties.BusinessConfig b, Duration defaultSilence, String environment) {
        return new Business(new BusinessId(b.id()), b.name(), b.phoneNumberId(), b.instructions(), b.fallbackReply(),
                b.ownerEmail(),
                b.silenceAfterBusinessReply() != null ? b.silenceAfterBusinessReply() : defaultSilence,
                b.agenda() == null ? null : AgendaSettingsFromConfig.settings(b.id(), b.agenda(), environment, b.demo()),
                b.country(), MetaPayer.parse(b.metaPayer()), openingHours(b), wabaId(b), b.whatsappApp());
    }

    /**
     * El waba-id de la ficha, si lo trae; una ficha con uno que no son dígitos no arranca. El marcador sin sustituir
     * (el script de alta lo rellena al cerrar el alta) tiene su propio mensaje: es el fallo que se espera. El valor no
     * va en el mensaje.
     */
    private static String wabaId(AssistantProperties.BusinessConfig b) {
        if (b.wabaId() == null || b.wabaId().isBlank()) {
            return null;
        }
        String wabaId = b.wabaId().strip();
        if (wabaId.startsWith("<waba-id")) {
            throw new IllegalStateException("La ficha del negocio " + b.id() + " tiene el marcador <waba-id> sin sustituir:"
                    + " el script lo rellena al cerrar el alta (infra/scripts/alta-negocio-prd.sh cerrar). Si el negocio"
                    + " aún no tiene alta, quita la línea waba-id de la ficha");
        }
        if (!WABA_ID.matcher(wabaId).matches()) {
            throw new IllegalStateException("El waba-id del negocio " + b.id() + " no es válido: tiene que ser el id"
                    + " numérico de su cuenta de WhatsApp (de 6 a 20 dígitos)");
        }
        return wabaId;
    }

    /** El horario de la ficha, si lo trae; una ficha con un horario que no cuadra no arranca. */
    private static OpeningHours openingHours(AssistantProperties.BusinessConfig b) {
        if (b.hours() == null || b.hours().isEmpty()) {
            if (b.closedDates() != null && !b.closedDates().isEmpty()) {
                throw new IllegalStateException("El negocio " + b.id() + " tiene closed-dates sin hours");
            }
            return null;
        }
        try {
            return new OpeningHours(AgendaSettingsFromConfig.hours(b.hours()),
                    b.closedDates() == null ? Set.of() : Set.copyOf(b.closedDates()));
        } catch (RuntimeException e) {
            throw new IllegalStateException("El horario del negocio " + b.id() + " no es válido: " + e.getMessage(), e);
        }
    }

    @Bean
    WhatsAppSender whatsAppSender(AssistantProperties properties) {
        return new WhatsAppCloudApiSender(WhatsAppCloudApiSender.restClient(properties.whatsapp().apiBaseUrl()),
                properties.whatsapp().accessTokens());
    }

    /** Con el correo encendido, el aviso va al log y al negocio; si no, solo al log. */
    @Bean
    BusinessNotifier businessNotifier(AssistantProperties properties, ExecutorService attendExecutor,
            AttentionTelemetry telemetry) {
        BusinessNotifier logOnly = new LogBusinessNotifier();
        String panelAddress = panelAddress(properties.panel(), properties.telemetry().environment());
        return emailClient(properties)
                .<BusinessNotifier>map(client -> new EmailBusinessNotifier(logOnly, client, attendExecutor, telemetry,
                        panelAddress))
                .orElse(logOnly);
    }

    /**
     * La dirección del panel que va en los avisos al negocio («pablocoviza.com/panel»): la pública de este entorno, y
     * solo con el panel encendido (apagado no se apunta ninguna consulta en él). null si no hay: los avisos mandan a
     * WhatsApp, como antes.
     */
    static String panelAddress(AssistantProperties.Panel panel, String environment) {
        if (panel == null || !panel.enabled()) {
            return null;
        }
        try {
            return PanelConfiguration.settings(panel, environment).publicAddress();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.panel está encendido: " + e.getMessage());
        }
    }

    @Bean
    OperatorNotifier operatorNotifier(AssistantProperties properties, ExecutorService attendExecutor) {
        OperatorNotifier logOnly = new LogOperatorNotifier();
        String operator = properties.email() == null ? null : properties.email().operatorAddress();
        if (operator == null || operator.isBlank()) {
            return logOnly;
        }
        return emailClient(properties)
                .<OperatorNotifier>map(client -> new EmailOperatorNotifier(logOnly, client, operator, attendExecutor))
                .orElse(logOnly);
    }

    /** Si el correo está encendido y le falta algo, la app no arranca. También lo usa el panel para su enlace. */
    static Optional<ScalewayEmailClient> emailClient(AssistantProperties properties) {
        AssistantProperties.EmailConfig e = properties.email();
        if (e == null || !e.enabled()) {
            return Optional.empty();
        }
        if (isBlank(e.apiBaseUrl()) || isBlank(e.projectId()) || isBlank(e.secretKey()) || isBlank(e.fromAddress())) {
            throw new IllegalStateException(
                    "assistant.email está encendido: faltan api-base-url, project-id, secret-key o from-address");
        }
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(5));
        requestFactory.setReadTimeout(Duration.ofSeconds(10));
        RestClient restClient = RestClient.builder()
                .baseUrl(e.apiBaseUrl())
                .requestFactory(requestFactory)
                .build();
        return Optional.of(new ScalewayEmailClient(restClient, e.secretKey(), e.projectId(), e.fromAddress()));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    @Bean
    QuotaLimits quotaLimits(AssistantProperties properties) {
        AssistantProperties.Quotas q = properties.quotas();
        return new QuotaLimits(q.maxMessagesPerContactPerDay(), q.monthlyBudgetEur(), q.alertPercent(),
                q.hardCutPercent() == null ? QuotaLimits.DEFAULT_HARD_CUT_PERCENT : q.hardCutPercent());
    }

    /** Los precios de application.yml, también para las pruebas que calculan gasto (WebChatSpend). */
    public static Pricing pricing(AssistantProperties.Pricing p) {
        Map<String, ModelPrice> prices = p.models().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> new ModelPrice(e.getValue().inputUsdPerMillion(), e.getValue().cacheReadUsdPerMillion(),
                                e.getValue().cacheWriteUsdPerMillion(), e.getValue().outputUsdPerMillion())));
        Map<String, MetaRates> rates = p.metaRates().entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey,
                        e -> new MetaRates(MetaRates.Currency.valueOf(e.getValue().currency().strip().toUpperCase(Locale.ROOT)),
                                e.getValue().service(), e.getValue().utility(), e.getValue().marketing())));
        return new Pricing(prices, p.usdToEur(), rates, p.freeServiceMessagesPerMonth(),
                p.voiceUsdPerMinute() == null ? Pricing.DEFAULT_VOICE_USD_PER_MINUTE : p.voiceUsdPerMinute());
    }

    @Bean
    CostCalculator costCalculator(AssistantProperties properties, List<AiProvider> aiProviders) {
        CostCalculator calculator = new CostCalculator(pricing(properties.pricing()));
        aiProviders.stream()
                .filter(provider -> !calculator.hasPriceFor(provider.name()))
                .findFirst()
                .ifPresent(provider -> {
                    throw new IllegalStateException("Falta el precio de " + provider.name() + " en assistant.pricing.models");
                });
        properties.businesses().stream()
                .map(b -> b.country() == null || b.country().isBlank() ? Business.DEFAULT_COUNTRY
                        : b.country().strip().toUpperCase(Locale.ROOT))
                .filter(country -> !calculator.hasRatesFor(country))
                .findFirst()
                .ifPresent(country -> {
                    throw new IllegalStateException("Falta la tarifa de Meta del país " + country
                            + " en assistant.pricing.meta-rates");
                });
        return calculator;
    }

    @Bean
    AiProviderChain aiProviderChain(List<AiProvider> aiProviders, AssistantProperties properties, Clock clock,
            AttentionTelemetry telemetry) {
        AssistantProperties.Chain c = properties.chain();
        return new AiProviderChain(aiProviders,
                new ChainSettings(c.retriesFirstProvider(), c.failuresToOpen(), c.openDuration(), c.requestTimeout()),
                clock, telemetry);
    }

    @Bean
    AttentionTelemetry attentionTelemetry(AssistantProperties properties, Clock clock) {
        return new JsonLineTelemetry(properties.telemetry().appVersion(), properties.telemetry().environment(), clock);
    }

    /**
     * Cada negocio configurado tiene su clave de seudónimo, y no sobra ninguna (sería una errata). Los negocios virtuales
     * de la demo por contacto no la tienen: la suya sale de la del negocio base (PrivacyKeys).
     */
    @Bean
    Pseudonymizer pseudonymizer(AssistantProperties properties, ContactSaltRepository salts, DemoSettings demo) {
        AssistantProperties.Privacy p = properties.privacy();
        Set<String> businesses = properties.businesses().stream()
                .map(AssistantProperties.BusinessConfig::id)
                .collect(Collectors.toSet());
        if (!businesses.equals(p.businessKeys().keySet())) {
            throw new IllegalStateException("assistant.privacy.business-keys debe tener una clave por negocio, ni más ni menos");
        }
        Map<BusinessId, byte[]> businessKeys = p.businessKeys().entrySet().stream()
                .collect(Collectors.toMap(e -> new BusinessId(e.getKey()), e -> decode(e.getValue())));
        return new Pseudonymizer(
                new PrivacyKeys(decode(p.lookupKey()), decode(p.messageKey()), p.messageKeyVersion(), businessKeys,
                        demo.baseBusiness()),
                salts);
    }

    private static byte[] decode(String base64Key) {
        try {
            return Base64.getDecoder().decode(base64Key);
        } catch (IllegalArgumentException e) {
            // Sin el valor en el mensaje: es una clave.
            throw new IllegalStateException("Una clave de assistant.privacy no está en base64");
        }
    }

    /**
     * La demo por contacto (docs/demo-por-contacto.md). El negocio base es el único con demo: true en las fichas: con más
     * de uno no arranca, y sin ninguno la demo por contacto está apagada y nada de ella interviene. Un negocio de las
     * fichas no puede llamarse «demo-…» si hay demo: sería el mismo id que el de un negocio virtual.
     */
    @Bean
    DemoSettings demoSettings(AssistantProperties properties) {
        List<String> bases = properties.businesses().stream()
                .filter(AssistantProperties.BusinessConfig::demo)
                .map(AssistantProperties.BusinessConfig::id)
                .toList();
        if (bases.size() > 1) {
            throw new IllegalStateException("Solo un negocio puede llevar demo: true, el de la demo por contacto; lo llevan: "
                    + String.join(", ", bases));
        }
        if (!bases.isEmpty()) {
            properties.businesses().stream()
                    .map(AssistantProperties.BusinessConfig::id)
                    .filter(id -> id.startsWith(DemoProfile.BUSINESS_PREFIX))
                    .findFirst()
                    .ifPresent(id -> {
                        throw new IllegalStateException("El negocio " + id + " empieza por «" + DemoProfile.BUSINESS_PREFIX
                                + "», que es el prefijo de las demos por contacto");
                    });
        }
        AssistantProperties.Demo d = properties.demo();
        return new DemoSettings(bases.isEmpty() ? null : new BusinessId(bases.getFirst()), d.linkTtl(), d.greeting(),
                d.greetingWithAgenda(), d.unknownReply(), d.handoffReply(), d.handoffReplyComplaint(), d.handoffReplyHealth(),
                d.monthlyBudgetEur(), d.totalMonthlyBudgetEur(), d.profileTtl());
    }

    /** Los negocios de las demos por contacto, con la ficha viva de Firestore. Sin demo, no analiza nada. */
    @Bean
    DemoProfiles demoProfiles(DemoSettings demo, BusinessRepository businesses, DemoProfileRepository profiles,
            AssistantProperties properties, CostCalculator costs, Clock clock) {
        if (!demo.enabled()) {
            return new DemoProfiles(profiles, profile -> {
                throw new IllegalStateException("La demo por contacto está apagada");
            }, demo.profileTtl(), clock);
        }
        Business base = businesses.findById(demo.baseBusiness())
                .orElseThrow(() -> new IllegalStateException("No está el negocio base de la demo " + demo.baseBusiness().value()));
        DemoBusinessFromYaml parser = new DemoBusinessFromYaml(base, properties.silenceAfterBusinessReply(),
                properties.telemetry().environment(), costs::hasRatesFor);
        return new DemoProfiles(profiles, parser::business, demo.profileTtl(), clock);
    }

    @Bean
    DemoResolver demoResolver(DemoSettings demo, DemoProfiles profiles, DemoLinkRepository links) {
        return new DemoResolver(demo, profiles, links);
    }

    @Bean
    BookingService bookingService(AgendaPort agenda, ProposalRepository proposals, UsageRepository usage,
            BusinessNotifier businessNotifier, ConsentRepository consents, AttentionTelemetry telemetry, Clock clock,
            AssistantProperties properties, PendingQuestionRepository questions) {
        return new BookingService(agenda, proposals, usage, businessNotifier, consents, telemetry, clock,
                ZoneId.of(properties.zone()), questions);
    }

    @Bean
    AttendMessageUseCase attendMessageUseCase(
            ProcessedMessageRepository processedMessages,
            Pseudonymizer pseudonymizer,
            BusinessRepository businesses,
            ContactPauseRepository pauses,
            UsageRepository usage,
            QuotaLimits limits,
            AiProviderChain chain,
            WhatsAppSender sender,
            CostCalculator costs,
            BusinessNotifier businessNotifier,
            OperatorNotifier operatorNotifier,
            AssistantProperties properties,
            Clock clock,
            AttentionTelemetry telemetry,
            BookingService bookingService,
            ContactActivityRepository activity,
            ConversationRepository conversations,
            ConversationSettings conversationSettings,
            BusinessControls controls,
            DemoResolver demos,
            DemoSettings demoSettings,
            VoiceSettings voiceSettings,
            VoiceNoteService voiceNotes,
            VoiceSwitch voiceSwitch) {
        AssistantProperties.Reply r = properties.reply();
        return new AttendMessageService(
                processedMessages, pseudonymizer, businesses, pauses, new QuotaPolicy(usage, limits, costs, demoSettings), chain,
                sender, usage, costs,
                businessNotifier, operatorNotifier, limits,
                new ReplySettings(r.maxOutputTokens(), r.shortMaxOutputTokens(), r.unsupportedTypeReply(), r.window(),
                        r.aiNotice(), r.delayApology(), r.delayApologyAfter(), r.handoffReply(), r.unknownReply(),
                        r.handoffReplyComplaint(), r.handoffReplyHealth(), r.agendaDownReply(), r.handoffReplyHealthNoApp()),
                clock, telemetry, bookingService, conversations, conversationSettings, activity, controls, demos,
                voiceSettings, voiceNotes, voiceSwitch);
    }

    /** El interruptor de la voz de cada negocio, con su caché de un minuto; sin interruptor, lo que valga para todos. */
    @Bean
    VoiceSwitch voiceSwitch(VoiceSwitchRepository repository, Clock clock, AssistantProperties properties) {
        AssistantProperties.Voice voice = properties.voice();
        return new VoiceSwitch(repository, clock, voice != null && voice.defaultOn());
    }

    /**
     * La etapa de voz: de la nota de un cliente a su texto. Con la voz apagada nadie la llama. A quien ya escribe en
     * valenciano se le escucha con castellano y valenciano en vez de castellano e inglés: en una llamada solo caben
     * dos idiomas (docs/voz/03-diseno.md, 3.6).
     */
    @Bean
    VoiceNoteService voiceNoteService(VoiceSettings voiceSettings, MediaDownloader downloader,
            TranscriptionPort transcription, VoiceQuota voiceQuota, AttentionTelemetry telemetry, Clock clock,
            AssistantProperties properties, ObjectProvider<GoogleAccessTokens> existing) {
        TranscriptionPort valencian = transcription instanceof ChirpTranscriptionAdapter
                ? chirp(properties, ChirpSettings.VALENCIAN_LANGUAGES, existing, clock, "assistant.voice")
                : transcription;
        return new VoiceNoteService(voiceSettings, downloader, transcription, valencian, voiceQuota, telemetry, clock);
    }

    /** Los topes y el coste de las notas de voz, con las mismas cuotas y avisos que el resto de la atención. */
    @Bean
    VoiceQuota voiceQuota(VoiceSettings voiceSettings, UsageRepository usage, QuotaLimits limits, CostCalculator costs,
            DemoSettings demoSettings, BusinessNotifier businessNotifier, OperatorNotifier operatorNotifier,
            AttentionTelemetry telemetry, Clock clock) {
        return new VoiceQuota(voiceSettings.limits(), usage, new QuotaPolicy(usage, limits, costs, demoSettings), costs,
                new BudgetNotices(usage, costs, businessNotifier, operatorNotifier, telemetry), telemetry, clock);
    }

    /** Las notas de voz entrantes: apagadas si no hay bloque assistant.voice. */
    @Bean
    VoiceSettings voiceSettings(AssistantProperties properties) {
        AssistantProperties.Voice v = properties.voice();
        return v == null ? VoiceSettings.OFF : new VoiceSettings(v.enabled(),
                new VoiceSettings.Texts(v.mediaFailedReply(), null, null, null, null, null, null, null), voiceLimits(v.limits()));
    }

    /** Los topes de gasto de la voz: los de application.yml sobre los de por defecto. */
    private static VoiceSettings.Limits voiceLimits(AssistantProperties.Limits c) {
        VoiceSettings.Limits d = VoiceSettings.Limits.DEFAULT;
        if (c == null) {
            return d;
        }
        return new VoiceSettings.Limits(d.maxNote(), d.maxNoteDemo(), d.stageDeadline(), d.maxConcurrent(),
                d.maxTranscriptChars(),
                c.monthlyBudgetEur() == null ? d.monthlyBudgetEur() : c.monthlyBudgetEur(),
                c.demoMonthlyBudgetEur() == null ? d.demoMonthlyBudgetEur() : c.demoMonthlyBudgetEur(),
                c.alertPercent() == null ? d.alertPercent() : c.alertPercent(),
                c.contactSecondsPerDay() == null ? d.contactSecondsPerDay() : c.contactSecondsPerDay(),
                d.reservationSeconds(),
                c.demoNotesPerDay() == null ? d.demoNotesPerDay() : c.demoNotesPerDay());
    }

    /** Speech-to-Text de Google en la UE: la multirregión eu o una región europea. */
    private static final Pattern SPEECH_HOST = Pattern.compile("(?:eu|europe-[a-z]+[0-9]+)-speech\\.googleapis\\.com");

    /**
     * A esa dirección van el audio y el token de la cuenta de servicio, así que solo vale https con el dominio exacto
     * de Speech-to-Text de Google en la UE, sin usuario, puerto, ruta ni parámetros: un dominio que solo se le parece
     * («eu-speech.googleapis.com.otro.example», «eu-speech.googleapis.com@otro.example») se llevaría las dos cosas.
     * La excepción es esta misma máquina (localhost o 127.0.0.1, con http y su puerto), para los tests y para probar
     * en local contra un servidor falso.
     */
    static void requireSpeechEndpoint(String baseUrl) {
        URI uri;
        try {
            uri = URI.create(baseUrl);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.voice.transcription.base-url no es una dirección");
        }
        String host = uri.getHost();
        boolean bare = uri.getRawUserInfo() == null && uri.getRawQuery() == null && uri.getRawFragment() == null
                && (uri.getRawPath() == null || uri.getRawPath().isEmpty());
        boolean loopback = "http".equals(uri.getScheme()) && ("127.0.0.1".equals(host) || "localhost".equals(host));
        if ("http".equals(uri.getScheme()) && !loopback) {
            throw new IllegalStateException("assistant.voice.transcription.base-url tiene que ser https: por ahí viaja"
                    + " el token de la cuenta de servicio");
        }
        boolean google = "https".equals(uri.getScheme()) && host != null && SPEECH_HOST.matcher(host).matches()
                && uri.getPort() == -1;
        if (!bare || !(google || loopback)) {
            throw new IllegalStateException("assistant.voice.transcription.base-url tiene que ser la dirección de"
                    + " Speech-to-Text de Google en la UE (https://eu-speech.googleapis.com): por ahí viajan el audio y"
                    + " el token de la cuenta de servicio");
        }
    }

    /** La descarga de los audios, con el token de cada número (el mismo del envío) y solo de dominios de Meta. */
    @Bean
    MediaDownloader mediaDownloader(AssistantProperties properties, Clock clock) {
        MediaDownloadSettings d = MediaDownloadSettings.DEFAULT;
        AssistantProperties.Voice v = properties.voice();
        if (v != null && v.download() != null) {
            AssistantProperties.Download c = v.download();
            d = new MediaDownloadSettings(c.maxBytes() == null ? d.maxBytes() : c.maxBytes(),
                    c.connectTimeout() == null ? d.connectTimeout() : c.connectTimeout(),
                    c.readTimeout() == null ? d.readTimeout() : c.readTimeout(),
                    c.hosts() == null || c.hosts().isEmpty() ? d.hosts() : c.hosts());
        }
        return new WhatsAppMediaDownloader(properties.whatsapp().apiBaseUrl(), properties.whatsapp().accessTokens(), d,
                new MetaMediaUrls(d.hosts())::allowed, clock);
    }

    /**
     * La transcripción con Chirp 3, con las credenciales de la aplicación (en Cloud Run, sa-wa-entrada). Si el alta
     * ya las tiene creadas (o un test pone las suyas), se usan esas; si no, se buscan la primera vez que haga falta
     * un token, no al arrancar: así la aplicación arranca donde no hay credenciales, como en los tests.
     *
     * <p>Con la voz apagada y sin proyecto (en local), una transcripción que falla siempre: nadie la llama. Con la
     * voz encendida, si falta el proyecto o la dirección no es https, la aplicación no arranca.
     */
    @Bean
    TranscriptionPort transcriptionPort(AssistantProperties properties, ObjectProvider<GoogleAccessTokens> existing,
            Clock clock) {
        AssistantProperties.Voice v = properties.voice();
        AssistantProperties.Transcription t = v == null ? null : v.transcription();
        boolean enabled = v != null && v.enabled();
        if (!enabled && (t == null || isBlank(t.project()))) {
            return (audio, deadline) -> new TranscriptionPort.Result.Failed(TranscriptionPort.Failure.ERROR, 0);
        }
        String baseUrl = t == null || isBlank(t.baseUrl()) ? ChirpSettings.DEFAULT_BASE_URL : t.baseUrl();
        requireSpeechEndpoint(baseUrl);
        ChirpSettings settings;
        try {
            settings = new ChirpSettings(baseUrl, t == null ? null : t.project(),
                    t == null || t.languages() == null || t.languages().isEmpty() ? ChirpSettings.DEFAULT_LANGUAGES : t.languages(),
                    t == null || t.timeout() == null ? ChirpSettings.DEFAULT_TIMEOUT : t.timeout());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("assistant.voice está encendido y assistant.voice.transcription no vale:"
                    + " hacen falta el proyecto (GCP_PROJECT), los idiomas (es-ES) y una espera positiva");
        }
        return new ChirpTranscriptionAdapter(settings, lazyTokens(existing), clock);
    }

    /**
     * El mismo Chirp 3, en el mismo punto y con el mismo proyecto que las notas de voz, pero con otros idiomas: los del
     * micrófono de un chat de la web (WebChatConfiguration) o los de quien escribe en valenciano por WhatsApp. En una
     * llamada solo caben dos idiomas (docs/voz/03-diseno.md, 3.6). Si falta el
     * proyecto o la dirección no vale, la aplicación no arranca: quien la pide la necesita.
     */
    static TranscriptionPort chirp(AssistantProperties properties, List<String> languages,
            ObjectProvider<GoogleAccessTokens> existing, Clock clock, String where) {
        AssistantProperties.Voice v = properties.voice();
        AssistantProperties.Transcription t = v == null ? null : v.transcription();
        String baseUrl = t == null || isBlank(t.baseUrl()) ? ChirpSettings.DEFAULT_BASE_URL : t.baseUrl();
        requireSpeechEndpoint(baseUrl);
        try {
            return new ChirpTranscriptionAdapter(new ChirpSettings(baseUrl, t == null ? null : t.project(), languages,
                    t == null || t.timeout() == null ? ChirpSettings.DEFAULT_TIMEOUT : t.timeout()),
                    lazyTokens(existing), clock);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(where + " está encendido y la transcripción no vale: hacen falta el proyecto"
                    + " (assistant.voice.transcription.project, GCP_PROJECT) y los idiomas como es-ES o en-US");
        }
    }

    /** Las credenciales de la aplicación, buscadas la primera vez que haga falta un token y no al arrancar. */
    private static GoogleAccessTokens lazyTokens(ObjectProvider<GoogleAccessTokens> existing) {
        GoogleAccessTokens ready = existing.getIfAvailable();
        AtomicReference<GoogleAccessTokens> created = new AtomicReference<>(ready);
        return () -> {
            GoogleAccessTokens current = created.get();
            if (current == null) {
                synchronized (created) {
                    current = created.get();
                    if (current == null) {
                        current = GoogleAccessTokens.applicationDefault();
                        created.set(current);
                    }
                }
            }
            return current.token();
        };
    }

    @Bean
    RecordMediaFailureUseCase recordMediaFailureUseCase(BusinessRepository businesses, VoiceSettings voiceSettings,
            AttentionTelemetry telemetry) {
        return new MediaFailureService(businesses, voiceSettings, telemetry);
    }

    /** Lo que el negocio gobierna desde su panel y la atención mira en cada mensaje (docs/panel-negocio.md, 5). */
    @Bean
    BusinessControls businessControls(ExcludedContactRepository excluded, BusinessPauseRepository businessPauses,
            PendingQuestionRepository questions, LearnedAnswerRepository learnedAnswers, Clock clock,
            AccountDisconnectionRepository accountDisconnections) {
        return new BusinessControls(excluded, businessPauses, questions, new LearnedAnswers(learnedAnswers, clock),
                accountDisconnections);
    }

    /** La memoria de 24 h: apagada si no hay bloque assistant.conversation. */
    @Bean
    ConversationSettings conversationSettings(AssistantProperties properties) {
        AssistantProperties.Conversation c = properties.conversation();
        if (c == null || c.retention() == null) {
            return ConversationSettings.OFF;
        }
        return new ConversationSettings(c.retention(),
                c.maxTurns() == null ? ConversationSettings.OFF.maxTurns() : c.maxTurns(),
                c.maxTurnChars() == null ? ConversationSettings.OFF.maxTurnChars() : c.maxTurnChars());
    }

    /** Cifra lo que se guarda de las conversaciones con una clave derivada de la de mensajes. */
    @Bean
    TextCipher textCipher(AssistantProperties properties) {
        AssistantProperties.Privacy p = properties.privacy();
        return new TextCipher(decode(p.messageKey()), p.messageKeyVersion());
    }

    @Bean
    WebhookSignatureVerifier webhookSignatureVerifier(AssistantProperties properties) {
        return new WebhookSignatureVerifier(properties.whatsapp().appSecret());
    }

    @Bean
    WebhookSettings webhookSettings(AssistantProperties properties) {
        return new WebhookSettings(properties.whatsapp().verifyToken());
    }

    @Bean
    IncomingMessageFromWebhookMapper incomingMessageFromWebhookMapper() {
        return new IncomingMessageFromWebhookMapper();
    }

    @Bean
    DeliveryStatusFromWebhookMapper deliveryStatusFromWebhookMapper() {
        return new DeliveryStatusFromWebhookMapper();
    }

    @Bean
    RecordDeliveryStatusUseCase recordDeliveryStatusUseCase(BusinessRepository businesses, Pseudonymizer pseudonymizer,
            AttentionTelemetry telemetry) {
        return new DeliveryStatusService(businesses, pseudonymizer, telemetry);
    }

    @Bean
    BusinessEchoFromWebhookMapper businessEchoFromWebhookMapper() {
        return new BusinessEchoFromWebhookMapper();
    }

    @Bean
    RecordBusinessEchoUseCase recordBusinessEchoUseCase(BusinessRepository businesses, Pseudonymizer pseudonymizer,
            ProcessedMessageRepository processedMessages, ContactPauseRepository pauses, Clock clock,
            AttentionTelemetry telemetry) {
        return new BusinessEchoService(businesses, pseudonymizer, processedMessages, pauses, clock, telemetry);
    }

    @Bean
    AccountUpdateFromWebhookMapper accountUpdateFromWebhookMapper() {
        return new AccountUpdateFromWebhookMapper();
    }

    @Bean
    RecordAccountUpdateUseCase recordAccountUpdateUseCase(BusinessRepository businesses,
            AccountDisconnectionRepository accountDisconnections, UsageRepository usage, OperatorNotifier operatorNotifier,
            BusinessNotifier businessNotifier, AttentionTelemetry telemetry, Clock clock) {
        return new AccountUpdateService(businesses, accountDisconnections, usage, operatorNotifier, businessNotifier,
                telemetry, clock);
    }
}
