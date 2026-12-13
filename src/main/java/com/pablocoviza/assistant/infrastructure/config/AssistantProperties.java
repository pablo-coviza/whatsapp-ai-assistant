package com.pablocoviza.assistant.infrastructure.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Toda la configuración del asistente. Si algo falta o no es válido, la app no arranca. webChats: los chats de la
 * web, por id. defaultWebChat: el que contesta en POST /web/chat, sin id (el de Pablo: así lo llama su web); los
 * demás, en /web/chat/{id}. webChatTemplate: lo común a los chats de los clientes (chat-web-plantilla.yml).
 */
@Validated
@ConfigurationProperties(prefix = "assistant")
public record AssistantProperties(
        @NotBlank String zone,
        @NotNull Duration processedMessageRetention,
        @NotNull Duration silenceAfterBusinessReply,
        @Valid @NotNull Storage storage,
        @Valid @NotNull Quotas quotas,
        @Valid @NotNull Chain chain,
        @Valid @NotNull Reply reply,
        @Valid Conversation conversation,
        @Valid @NotNull Pricing pricing,
        @Valid @NotNull Ai ai,
        @Valid @NotNull WhatsApp whatsapp,
        @Valid @NotNull Privacy privacy,
        @Valid @NotNull Telemetry telemetry,
        @Valid EmailConfig email,
        @Valid Signup signup,
        @Valid Tick tick,
        @Valid Panel panel,
        @Valid @NotNull Demo demo,
        @Valid @NotEmpty List<BusinessConfig> businesses,
        Map<String, @Valid WebChatConfig> webChats,
        String defaultWebChat,
        @Valid WebChatTemplate webChatTemplate,
        @Valid Voice voice) {

    /**
     * Las notas de voz entrantes (VoiceSettings, docs/voz/03-diseno.md). Sin el bloque, apagadas. enabled: el
     * interruptor general. defaultOn: la voz para todos (ASSISTANT_VOICE_DEFAULT_ON); quien no tiene interruptor
     * propio va encendido, también una demo recién subida; sin él, apagado. mediaFailedReply: lo que se contesta
     * cuando Meta no pudo descargar un medio que no es un audio; vacío, el texto por defecto. download: la descarga del audio; sin el bloque, o sin alguno de sus
     * valores, los de MediaDownloadSettings.DEFAULT. limits: los topes de gasto; sin el bloque, los de por defecto.
     * businesses: solo con el almacén en memoria (una instancia, desarrollo y tests), los negocios con la voz
     * encendida; con Firestore, el interruptor de cada negocio lo pone infra/scripts/voz-entrante.sh y esto no se lee.
     */
    public record Voice(boolean enabled, boolean defaultOn, String mediaFailedReply, @Valid Download download,
            @Valid Transcription transcription, @Valid Limits limits, List<String> businesses) {
    }

    /**
     * Los topes de gasto de la voz (VoiceSettings.Limits, docs/voz/03-diseno.md, 3.13): euros de voz al mes por
     * negocio y por demo, a qué porcentaje se avisa a Pablo, segundos de audio por contacto y día, y notas por demo y
     * día. Lo que falte, los decididos por Pablo el 12/11/2026.
     */
    public record Limits(@DecimalMin(value = "0", inclusive = false) BigDecimal monthlyBudgetEur,
            @DecimalMin(value = "0", inclusive = false) BigDecimal demoMonthlyBudgetEur,
            @Min(1) @Max(100) Integer alertPercent, @Min(60) Integer contactSecondsPerDay, @Min(1) Integer demoNotesPerDay) {
    }

    /**
     * La transcripción con Chirp 3 (ChirpSettings): el punto de la multirregión eu, el proyecto de Google Cloud, los
     * idiomas por orden y la espera de cada llamada. Lo que falte, por defecto; el proyecto solo hace falta con la
     * voz encendida.
     */
    public record Transcription(String baseUrl, String project, List<String> languages, Duration timeout) {
    }

    /**
     * La descarga de un audio de WhatsApp (MediaDownloadSettings): el tope de bytes, las esperas y los dominios de
     * Meta de los que se acepta la dirección de descarga.
     */
    public record Download(@Min(1) Integer maxBytes, Duration connectTimeout, Duration readTimeout, List<String> hosts) {
    }

    /**
     * memory: contadores en memoria, solo para una instancia o desarrollo.
     * firestore: compartidos entre instancias; necesario para escalar.
     */
    public record Storage(@NotNull StorageType type, @Valid Firestore firestore) {
    }

    public enum StorageType {
        MEMORY,
        FIRESTORE
    }

    public record Firestore(String project, String databaseId) {
    }

    /** hardCutPercent: tope duro, en % del presupuesto; sin él, 150. */
    public record Quotas(
            @Min(1) int maxMessagesPerContactPerDay,
            @NotNull @DecimalMin("0.01") BigDecimal monthlyBudgetEur,
            @Min(1) @Max(99) int alertPercent,
            @Min(100) Integer hardCutPercent) {
    }

    public record Chain(
            @Min(0) int retriesFirstProvider,
            @Min(1) int failuresToOpen,
            @NotNull Duration openDuration,
            @NotNull Duration requestTimeout) {
    }

    /**
     * aiNotice y delayApology: vacíos, no se ponen. delayApologyAfter es obligatorio si hay disculpa. handoffReply,
     * unknownReply, handoffReplyComplaint, handoffReplyHealth y handoffReplyHealthNoApp: vacíos, los textos por defecto
     * de ReplySettings.
     */
    public record Reply(
            @Min(1) int maxOutputTokens,
            @Min(1) int shortMaxOutputTokens,
            @NotBlank String unsupportedTypeReply,
            @NotNull Duration window,
            String aiNotice,
            String delayApology,
            Duration delayApologyAfter,
            String handoffReply,
            String unknownReply,
            String handoffReplyComplaint,
            String handoffReplyHealth,
            String agendaDownReply,
            String handoffReplyHealthNoApp) {
    }

    /**
     * La memoria de 24 h con cada contacto de WhatsApp (ConversationSettings). Sin el bloque, apagada. retention de
     * 24 h como mucho; maxTurns y maxTurnChars, los turnos que van a la IA y a cuánto se recorta cada uno.
     */
    public record Conversation(Duration retention, Integer maxTurns, Integer maxTurnChars) {
    }

    /**
     * usdToEur: euros por dólar, el del mes. Los precios de modelos van en dólares. metaRates: por país (código ISO
     * de dos letras, en minúsculas en el YAML), con la moneda de la lista de Meta de ese país; España es obligatoria.
     * voiceUsdPerMinute: dólares por minuto de nota de voz transcrita; sin él, el precio de Chirp 3.
     */
    public record Pricing(
            @NotNull @DecimalMin("0.01") BigDecimal usdToEur,
            @Min(0) long freeServiceMessagesPerMonth,
            @NotEmpty Map<String, @Valid MetaRatesConfig> metaRates,
            @NotEmpty Map<String, @Valid ModelPriceConfig> models,
            @DecimalMin(value = "0", inclusive = false) BigDecimal voiceUsdPerMinute) {
    }

    /** currency: EUR o USD. Las tres tarifas son obligatorias: un país a medias no arranca. */
    public record MetaRatesConfig(
            @NotBlank String currency,
            @NotNull @DecimalMin("0") BigDecimal service,
            @NotNull @DecimalMin("0") BigDecimal utility,
            @NotNull @DecimalMin("0") BigDecimal marketing) {
    }

    /** Todos obligatorios: un proveedor sin tarifa para algún tipo de token no arranca. */
    public record ModelPriceConfig(
            @NotNull @DecimalMin("0") BigDecimal inputUsdPerMillion,
            @NotNull @DecimalMin("0") BigDecimal cacheReadUsdPerMillion,
            @NotNull @DecimalMin("0") BigDecimal cacheWriteUsdPerMillion,
            @NotNull @DecimalMin("0") BigDecimal outputUsdPerMillion) {
    }

    public record Ai(@Valid ClaudeVertex claudeVertex, @Valid GeminiVertex geminiVertex, @Valid ClaudeBedrock claudeBedrock) {
    }

    /**
     * effort: el esfuerzo que se pide a Claude (low, medium, high, xhigh o max), o vacío para no pedir ninguno. Solo lo
     * admiten los modelos de la 4.6 en adelante y Haiku 5.5 (Anthropic, «Effort», 1/11/2026): a un modelo que no lo admite
     * (Haiku 4.5) hay que dejarlo vacío, o la llamada falla.
     */
    public record ClaudeVertex(boolean enabled, String project, String region, String model, String effort) {
    }

    public record GeminiVertex(boolean enabled, String project, String location, String model) {
    }

    /**
     * Claude en Amazon Bedrock, plan B de la IA (infra/README.md, paso 19), apagado hasta que Pablo lo decida. Sin
     * claves de AWS: el asistente cambia un token de Google por credenciales del rol roleArn (StsWebIdentityCredentials)
     * y lo pide con la audiencia audience, la misma que fija el rol (infra/aws/bedrock). Con enabled, region, model,
     * roleArn y audience son obligatorios. effort, como en ClaudeVertex: vacío con Haiku 4.5, que no lo admite.
     * stsEndpoint y baseUrl, vacíos: solo los tests los rellenan, con servidores locales. Aunque no tengan variable propia
     * en application.yml, Spring los casa con ASSISTANT_AI_CLAUDEBEDROCK_BASEURL y ASSISTANT_AI_CLAUDEBEDROCK_STSENDPOINT:
     * por eso, si no están vacíos, AiProvidersConfiguration exige https y el host de AWS de una región de la UE (localhost
     * y 127.0.0.1 aparte).
     */
    public record ClaudeBedrock(
            boolean enabled,
            String region,
            String model,
            String effort,
            String roleArn,
            String audience,
            String stsEndpoint,
            String baseUrl) {
    }

    /** appId: el id de la app de Meta (no es secreto; META_APP_ID); solo hace falta con el alta encendida. */
    public record WhatsApp(
            @NotBlank String apiBaseUrl,
            @NotBlank String appSecret,
            @NotBlank @Size(min = 16) String verifyToken,
            @NotEmpty Map<String, String> accessTokens,
            String appId) {
    }

    /**
     * El alta con Embedded Signup (infra/README.md, paso 15). enabled: SIGNUP_ENABLED. configId: la configuración
     * de Embedded Signup de la app (META_SIGNUP_CONFIG_ID). invitationKey: la clave HMAC de las invitaciones, en
     * base64 (va en assistant-secrets; la crea alta-negocio-prd.sh). host: si no está vacío, la página solo
     * contesta a ese host. secretProject y secretName: dónde guarda cada alta (una versión nueva del secreto
     * «altas» de Secret Manager, por su API REST en secretManagerBaseUrl).
     */
    public record Signup(
            boolean enabled,
            String configId,
            String invitationKey,
            String host,
            String secretProject,
            String secretName,
            String secretManagerBaseUrl) {
    }

    /**
     * Claves en base64, de 32 bytes o más (openssl rand -base64 32). Van en el
     * fichero de credenciales. businessKeys: una por id de negocio.
     */
    public record Privacy(
            @NotBlank String lookupKey,
            @NotBlank String messageKey,
            @Min(1) int messageKeyVersion,
            @NotEmpty Map<String, String> businessKeys) {
    }

    /** appVersion: la del pom. environment: dev, stg o prd, como pide el esquema de eventos. */
    public record Telemetry(
            @NotBlank String appVersion,
            @NotBlank @jakarta.validation.constraints.Pattern(regexp = "dev|stg|prd") String environment) {
    }

    /**
     * Avisos por correo con Scaleway Transactional Email. Sin este bloque o con
     * enabled a false, los avisos solo van al log. secretKey, projectId y
     * operatorAddress van en el fichero de credenciales.
     */
    public record EmailConfig(
            boolean enabled,
            String apiBaseUrl,
            String projectId,
            String secretKey,
            @jakarta.validation.constraints.Email String fromAddress,
            @jakarta.validation.constraints.Email String operatorAddress) {
    }

    /**
     * Un chat de la web, por id en assistant.web-chats (docs/chat-web-api.md): el de Pablo en chat-web.yml y el de
     * cada cliente en assistant-businesses (config/chats-web/). Sin enabled a true, no existe. Encendido, si le falta
     * algo la app no arranca (WebChatConfiguration); apagado, puede estar a medias.
     * Si su id es el de un negocio de WhatsApp, es ese negocio (decidido por Pablo el 26/10/2026): su nombre, su ficha
     * y su presupuesto salen de él, y el chat no puede traer name, instructions ni monthlyBudgetEur. Si no, los lleva
     * él. allowedOrigins: las webs que lo pueden llamar desde el navegador (CORS; admite «*» en el subdominio).
     * Lo que no lleve, sale de assistant.web-chat-template; los de ownRules (el de Pablo), como antes: maxOutputTokens
     * del de assistant.reply y maxMessagesPerConversationPerDay y monthlyBudgetEur de assistant.quotas.
     * stripOpeningExclamation: quita el signo que abre una exclamación de lo que contesta la IA (el de Pablo: sus textos
     * van sin él y la norma sola no bastó, 1/12/2026); sin él, false: la respuesta sale como la escribe la IA.
     */
    public record WebChatConfig(
            boolean enabled,
            List<String> allowedOrigins,
            String name,
            String instructions,
            String fallbackReply,
            String limitReply,
            @Min(1) Integer maxOutputTokens,
            @Min(1) Integer maxMessageChars,
            @Min(0) Integer maxHistoryTurns,
            @Min(1) Integer maxHistoryTurnChars,
            @Min(1) Integer maxMessagesPerIpPerDay,
            @Min(1) Integer maxMessagesPerDay,
            @Min(1) Integer maxMessagesPerConversationPerDay,
            @DecimalMin("0.01") BigDecimal monthlyBudgetEur,
            boolean stripOpeningExclamation,
            @Valid WebChatAudioConfig audio) {
    }

    /**
     * El micrófono de un chat de la web (WebChatAudioSettings, docs/chat-web-api.md, «Audio»). enabled: apagado si no
     * se dice. maxSeconds: lo más que dura un audio. maxBytes: lo más que pesa. Los topes de audios por conversación,
     * por IP y del chat entero, todos por día. monthlyBudgetEur: lo que el chat puede gastar en transcripción al mes.
     * languages: los idiomas que se esperan, por orden. Lo que falte, lo decidido por Pablo el 12/12/2026: 30 s, 5, 10
     * y 100 audios, 1 € y es-ES con en-US.
     */
    public record WebChatAudioConfig(
            boolean enabled,
            @Min(1) @Max(58) Integer maxSeconds,
            @Min(1) Integer maxBytes,
            @Min(1) Integer maxPerConversationPerDay,
            @Min(1) Integer maxPerIpPerDay,
            @Min(1) Integer maxPerDay,
            @DecimalMin("0.01") BigDecimal monthlyBudgetEur,
            List<String> languages) {
    }

    /**
     * Lo común a los chats de la web de los clientes (chat-web-plantilla.yml). rules: las normas de un chat de web,
     * detrás de la ficha («{negocio}», su nombre). fallbackReply y limitReply: las respuestas fijas si el chat no lleva
     * las suyas. Los topes: los de un chat que no lleva los suyos. maxInstructionsChars: lo más que pueden medir la
     * ficha y las normas juntas. ownRules: los chats que llevan sus normas en su ficha y no reciben nada de aquí.
     */
    public record WebChatTemplate(
            @NotBlank String rules,
            @NotBlank String fallbackReply,
            @NotBlank String limitReply,
            @Min(1) int maxOutputTokens,
            @Min(1) int maxMessageChars,
            @Min(0) int maxHistoryTurns,
            @Min(1) int maxHistoryTurnChars,
            @Min(1) int maxMessagesPerIpPerDay,
            @Min(1) int maxMessagesPerDay,
            @Min(1) int maxMessagesPerConversationPerDay,
            @Min(1) int maxInstructionsChars,
            List<String> ownRules) {
    }

    /**
     * La demo por contacto (docs/demo-por-contacto.md), que solo actúa si una ficha lleva demo: true (el negocio base).
     * linkTtl: cuánto dura el vínculo de un contacto con su demo (de 1 s a 30 días; lo valida DemoSettings). greeting: el
     * saludo fijo con el que se contesta al código «DEMO-&lt;id&gt;»; greetingWithAgenda, el mismo saludo cuando la ficha de
     * la demo lleva agenda (es el que puede invitar a pedir una cita). unknownReply, handoffReply, handoffReplyComplaint y
     * handoffReplyHealth: lo que una demo contesta donde un negocio de verdad pasaría el mensaje al negocio y se callaría;
     * vacíos, los textos por defecto de DemoSettings. monthlyBudgetEur: el presupuesto del mes de cada demo «demo-…»;
     * totalMonthlyBudgetEur: el de todas juntas con el negocio base (no menor que el de una); profileTtl: cuánto vale un
     * perfil desde que se subió (positivo). Los tres los valida DemoSettings. Sin variables de entorno ni Terraform.
     */
    public record Demo(@NotNull Duration linkTtl, @NotBlank String greeting, @NotBlank String greetingWithAgenda,
            String unknownReply, String handoffReply, String handoffReplyComplaint, String handoffReplyHealth,
            @NotNull BigDecimal monthlyBudgetEur, @NotNull BigDecimal totalMonthlyBudgetEur, @NotNull Duration profileTtl) {
    }

    /**
     * ownerEmail: correo del negocio para los avisos; opcional. silenceAfterBusinessReply: cuánto se calla
     * el asistente con un contacto tras una respuesta a mano del negocio; opcional (sin él, el valor global).
     * agenda: si el negocio reserva por WhatsApp (docs/agenda-citas.md); opcional. demo: un negocio inventado
     * para enseñar el asistente (la demo de pablocoviza.com); solo él puede tener la agenda de pruebas en
     * producción. Sin poner, false. country: el país del número, código ISO de dos letras (sin él, es); tiene que
     * tener tarifa en assistant.pricing.meta-rates. metaPayer: quién paga a Meta los mensajes, «negocio» (con Tech
     * Provider, en su tarjeta) o «pablo» (el número cuelga de la cuenta de Pablo); sin él, pablo. hours y closedDates:
     * el horario del negocio, como el de la agenda (por día de la semana en inglés, tramos «10:00-14:00», y días
     * cerrados), para decirle al cliente cuándo le contesta una persona cuando pasa al negocio; opcional (sin él vale
     * el de la agenda, y sin agenda no se promete hora). wabaId: el id de la cuenta de WhatsApp de la que cuelga su
     * número (la WABA), la que Meta pone en cada account_update; solo dígitos (de 6 a 20). Lo rellena el script de
     * alta al cerrarla; opcional (sin él, los avisos de su cuenta se anotan como «sin negocio»). whatsappApp: el
     * negocio tiene su número en la app WhatsApp Business (un alta con coexistencia) y ve ahí los chats; sin poner,
     * false: solo contesta desde su panel, y los avisos le mandan ahí y no a WhatsApp.
     */
    public record BusinessConfig(
            @NotBlank String id,
            @NotBlank String name,
            @NotBlank String phoneNumberId,
            String wabaId,
            @NotBlank String instructions,
            @NotBlank String fallbackReply,
            @jakarta.validation.constraints.Email String ownerEmail,
            Duration silenceAfterBusinessReply,
            @Valid AgendaConfig agenda,
            boolean demo,
            String country,
            String metaPayer,
            Map<String, List<String>> hours,
            List<LocalDate> closedDates,
            boolean whatsappApp) {
    }

    /**
     * La agenda de un negocio (docs/agenda-citas.md, 4.1). type: test, la agenda de pruebas en Firestore (la
     * única que hay; con environment prd la app no arranca, salvo en un negocio de demostración). hours: por día de la semana en inglés (monday...),
     * tramos «10:00-14:00». Lo demás lo valida AgendaSettings al arrancar.
     */
    /**
     * type: test (la agenda de pruebas: staging y la demo) u own (la agenda del negocio en el asistente, en
     * producción). professional (uno, sin nombre) o professionals (varios, con nombre): uno de los dos. retention:
     * cuánto se guardan las citas después de acabar; sin él, 7 días. reminders: los recordatorios del día antes,
     * opcional.
     */
    public record AgendaConfig(
            @NotBlank String type,
            @NotBlank String address,
            String professional,
            List<@Valid AgendaProfessionalConfig> professionals,
            Duration retention,
            @NotEmpty List<@Valid AgendaServiceConfig> services,
            @NotEmpty Map<String, List<String>> hours,
            List<LocalDate> closedDates,
            @NotNull Duration step,
            Duration buffer,
            @NotNull Duration minNotice,
            @Min(1) int horizonDays,
            @Min(1) int maxUpcomingPerContact,
            @Min(1) int maxActionsPerContactPerDay,
            @NotNull Duration proposalTtl,
            @Valid AgendaReminderConfig reminders) {
    }

    public record AgendaProfessionalConfig(@NotBlank String id, String name) {
    }

    /**
     * Los recordatorios del día antes (docs/recordatorios.md): template, el nombre de la plantilla de utilidad
     * aprobada en la cuenta de WhatsApp del negocio; language, su código de idioma (sin él, es_ES).
     */
    public record AgendaReminderConfig(@NotBlank String template, String language) {
    }

    /**
     * El tick de los recordatorios (POST /internal/tick, infra/README.md, paso 16). enabled: TICK_ENABLED. audience:
     * la audiencia del token OIDC que manda Cloud Scheduler (TICK_AUDIENCE); caller: la cuenta de servicio que lo
     * firma (TICK_CALLER). Con el tick encendido hacen falta los dos.
     */
    public record Tick(boolean enabled, String audience, String caller) {
    }

    /**
     * El panel del negocio (GET /panel, docs/panel-negocio.md; infra/README.md, paso 17). enabled: PANEL_ENABLED.
     * host: si no está vacío, la página solo contesta a ese host y el enlace del correo va a él (PANEL_HOST). linkKey:
     * la clave HMAC de los enlaces y las sesiones, en base64 (va en assistant-secrets; la crea panel-prd.sh). Con el
     * panel encendido hace falta la clave y el correo encendido. publicUrls: la dirección pública del panel por
     * entorno (dev, stg, prd), la que va en los correos al negocio; el entorno que no esté no tiene (PanelSettings).
     */
    public record Panel(boolean enabled, String host, String linkKey, Map<String, String> publicUrls) {

        /** La dirección pública del panel en ese entorno; null si no tiene. */
        public String publicUrl(String environment) {
            return publicUrls == null || environment == null ? null : publicUrls.get(environment);
        }
    }

    /** aliases: opcional, otras formas de nombrar el servicio en un texto (docs/agenda-citas.md, 13). */
    public record AgendaServiceConfig(
            @NotBlank String id,
            @NotBlank String name,
            @NotNull Duration duration,
            @NotNull @DecimalMin("0") BigDecimal priceEur,
            List<String> aliases) {
    }
}
