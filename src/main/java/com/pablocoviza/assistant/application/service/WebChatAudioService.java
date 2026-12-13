package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.TranscribeWebChatAudioUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.port.out.UsageRepository;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.settings.WebChatAudioSettings;
import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceChannel;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.domain.model.Transcript;
import com.pablocoviza.assistant.domain.model.WebChatAudio;
import com.pablocoviza.assistant.domain.model.WebChatTranscript;
import com.pablocoviza.assistant.domain.model.WebChatTranscript.Kind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * El micrófono de los chats de la web (docs/chat-web-api.md, «Audio»): del audio que graba el visitante a su texto,
 * que vuelve al navegador para que lo vea en la caja y lo envíe él. Aquí no se contesta: transcribir y contestar no
 * caben en los 10 s que Cloud Run da a cada petición, y así el visitante ve lo que se ha entendido antes de mandarlo.
 *
 * <p>Antes de transcribir, lo que no cuesta nada (el tipo, el peso y la duración que dice el navegador) y los topes,
 * en este orden: los audios de la IP en el día, los de la conversación, los del chat entero y el gasto de voz del mes.
 * Como en el chat escrito, el tope del chat entero solo cuenta lo que ha pasado los otros dos. El gasto se cuenta y se
 * corta como el de las notas de voz de WhatsApp (VoiceQuota), con los límites de cada chat: la duración que dice el
 * navegador puede mentir, así que lo que se suma es lo que factura quien transcribe.
 *
 * <p>El audio solo vive en memoria y dentro de transcribe: al salir, por cualquier camino, sus bytes se borran. Ni
 * el audio, ni el texto, ni la IP, ni el id de la conversación se escriben en un log ni en un evento. Emite un evento
 * transcripcion por audio, sin el seudónimo de la conversación: no se sabe si el audio habla de salud (I10).
 */
public class WebChatAudioService implements TranscribeWebChatAudioUseCase {

    private static final Logger log = LoggerFactory.getLogger(WebChatAudioService.class);
    /** Como el chat escrito: Cloud Run corta la petición a los 10 s, así que la transcripción acaba antes de los 9. */
    static final Duration DEADLINE = Duration.ofSeconds(9);
    /** Cuántos audios de un chat se transcriben a la vez en una instancia: acota la memoria y las llamadas a Google. */
    static final int MAX_CONCURRENT = 2;
    /** Cuenta los audios del chat entero en el día, en el mismo contador que los de una conversación. */
    static final ContactPseudonym WHOLE_DAY = new ContactPseudonym("chat-web-audio-total-del-dia");
    /** Lo que graban los navegadores: Chrome, WebM; Firefox, Ogg; Safari, MP4. */
    private static final List<String> ADMITTED = List.of("audio/webm", "audio/ogg", "audio/mp4");

    private final Map<BusinessId, Chat> chats = new LinkedHashMap<>();
    private final Pseudonymizer pseudonymizer;
    private final UsageRepository usage;
    private final OperatorNotifier operatorNotifier;
    private final AttentionTelemetry telemetry;
    private final Clock clock;

    /** Un chat con el audio encendido: sus ajustes de chat, los del audio y quien transcribe con sus idiomas. */
    public record AudioChat(WebChatSettings chat, WebChatAudioSettings audio, TranscriptionPort transcription) {
    }

    public WebChatAudioService(List<AudioChat> chats, Pseudonymizer pseudonymizer, UsageRepository usage,
            CostCalculator costs, BusinessNotifier businessNotifier, OperatorNotifier operatorNotifier,
            AttentionTelemetry telemetry, Clock clock) {
        BudgetNotices notices = new BudgetNotices(usage, costs, businessNotifier, operatorNotifier, telemetry);
        for (AudioChat chat : chats) {
            WebChatSettings c = chat.chat();
            WebChatAudioSettings a = chat.audio();
            if (!c.business().equals(a.chat())) {
                throw new IllegalArgumentException("El audio no es de ese chat de la web: " + a.chat().value());
            }
            Business business = new Business(c.business(), c.name(), "chat-web", c.instructions(), c.fallbackReply(),
                    c.ownerEmail(), null, null, c.country(), c.metaPayer());
            // Los topes de gasto de VoiceQuota, con lo de este chat. Se le trata como a una demo, que es lo que es para
            // esos topes: no hay un negocio detrás al que avisar (los avisos van solo a Pablo) y su tope del mes es el
            // corto. Los audios por conversación, por IP y por día los cuenta este servicio, así que el tope de notas de
            // una demo y el de segundos por contacto se dejan donde no cortan.
            VoiceSettings.Limits limits = new VoiceSettings.Limits(a.maxDuration(), a.maxDuration(), DEADLINE,
                    MAX_CONCURRENT, a.maxTranscriptChars(), a.monthlyBudgetEur(), a.monthlyBudgetEur(), a.alertPercent(),
                    Math.max(60, a.maxPerConversationPerDay() * 60), 60, Integer.MAX_VALUE / 2);
            VoiceQuota quota = new VoiceQuota(limits, usage, new QuotaPolicy(usage, c.quotas(), costs), costs, notices,
                    telemetry, clock);
            if (this.chats.put(c.business(), new Chat(c, a, business, chat.transcription(), quota,
                    new Semaphore(MAX_CONCURRENT, true))) != null) {
                throw new IllegalArgumentException("Chat de la web repetido: " + c.business().value());
            }
        }
        this.pseudonymizer = pseudonymizer;
        this.usage = usage;
        this.operatorNotifier = operatorNotifier;
        this.telemetry = telemetry;
        this.clock = clock;
    }

    @Override
    public Optional<WebChatAudioSettings> audio(BusinessId chat) {
        return Optional.ofNullable(chats.get(chat)).map(Chat::audio);
    }

    /** Emite exactamente un evento transcripcion por audio, también si algo falla. */
    @Override
    public WebChatTranscript transcribe(WebChatAudio audio) {
        Chat chat = chats.get(audio.chat());
        if (chat == null) {
            throw new IllegalArgumentException("No hay ningún chat de la web con el audio encendido con ese id");
        }
        Note note = new Note(chat, pseudonymizer.messageRef("chat-web-audio:" + UUID.randomUUID()));
        try {
            WebChatTranscript transcript = listen(chat, audio, note);
            log.info("Audio del chat de la web {} {}: {}", chat.settings.business().value(), note.ref,
                    note.result.wire());
            return transcript;
        } catch (RuntimeException e) {
            // Los puertos de la voz no lanzan; si algo lo hace (el almacén de los topes), el visitante recibe su respuesta.
            log.error("El audio del chat de la web {} {} ha fallado: {}", chat.settings.business().value(), note.ref,
                    SafeErrors.describe(e));
            return note.end(Kind.FAILED, note.transcriptionMs == null ? TranscriptionResult.SIN_RESERVA
                    : TranscriptionResult.TRANSCRIPCION_FALLIDA);
        } finally {
            // El audio se suelta aquí, pase lo que pase: nada lo guarda fuera de este método.
            Arrays.fill(audio.bytes(), (byte) 0);
        }
    }

    private WebChatTranscript listen(Chat chat, WebChatAudio audio, Note note) {
        WebChatAudioSettings settings = chat.audio;
        BusinessId id = chat.settings.business();
        Instant deadline = clock.instant().plus(DEADLINE);
        // Lo que no cuesta nada, antes de contar nada: un audio que no vale no gasta el cupo de nadie.
        String mimeType = audio.mimeType().strip().toLowerCase(Locale.ROOT);
        if (ADMITTED.stream().noneMatch(mimeType::startsWith)) {
            return note.end(Kind.UNSUPPORTED, TranscriptionResult.FORMATO);
        }
        note.bytes = audio.bytes().length;
        if (audio.bytes().length == 0) {
            return note.end(Kind.UNSUPPORTED, TranscriptionResult.FORMATO);
        }
        if (audio.bytes().length > settings.maxBytes()) {
            return note.end(Kind.TOO_LONG, TranscriptionResult.DEMASIADO_GRANDE);
        }
        if (!audio.declaredDuration().isPositive()) {
            return note.end(Kind.UNSUPPORTED, TranscriptionResult.FORMATO);
        }
        note.duration = audio.declaredDuration();
        if (audio.declaredDuration().compareTo(settings.maxDuration()) > 0) {
            return note.end(Kind.TOO_LONG, TranscriptionResult.DEMASIADO_LARGO);
        }

        // Los topes. Con el id del chat dentro, como en el chat escrito, y con «audio» delante: son contadores aparte
        // de los de los mensajes escritos, y un visitante no gasta con sus audios su cupo de mensajes.
        LocalDate today = LocalDate.now(clock);
        String chatId = id.value();
        ContactPseudonym ip = pseudonymizer.webPseudonymOf("audio-ip:" + chatId + ":" + today + ":" + audio.clientIp());
        if (usage.incrementContactMessages(id, ip, today) > settings.maxPerIpPerDay()) {
            return note.end(Kind.LIMIT, TranscriptionResult.TOPE_IP);
        }
        ContactPseudonym conversation = pseudonymizer.webPseudonymOf(
                "audio-conversacion:" + chatId + ":" + audio.conversationId());
        if (usage.incrementContactMessages(id, conversation, today) > settings.maxPerConversationPerDay()) {
            return note.end(Kind.LIMIT, TranscriptionResult.TOPE_CONTACTO);
        }
        if (usage.incrementContactMessages(id, WHOLE_DAY, today) > settings.maxPerDay()) {
            if (usage.markOnce("chat-web-audio:%s:%s:tope-dia".formatted(chatId, today))) {
                operatorNotifier.notify(OperatorNotice.webChatBudget("El chat de la web de " + chat.settings.name()
                        + " ha llegado a su tope de " + settings.maxPerDay()
                        + " audios hoy. Hasta mañana el micrófono no transcribe; a lo escrito sigue contestando."));
            }
            return note.end(Kind.LIMIT, TranscriptionResult.TOPE_DIA);
        }
        VoiceQuota.Reservation reservation;
        switch (chat.quota.admit(chat.business, conversation, true)) {
            case VoiceQuota.Admission.Denied denied -> {
                return switch (denied.why()) {
                    case TOPE_MES -> note.end(Kind.LIMIT, TranscriptionResult.TOPE_VOZ_MES);
                    case TOPE_CONTACTO -> note.end(Kind.LIMIT, TranscriptionResult.TOPE_CONTACTO);
                    case TOPE_DEMO -> note.end(Kind.LIMIT, TranscriptionResult.TOPE_DIA);
                    case SIN_RESERVA -> note.end(Kind.FAILED, TranscriptionResult.SIN_RESERVA);
                };
            }
            case VoiceQuota.Admission.Reserved reserved -> reservation = reserved.reservation();
        }
        // settled: la reserva ya se ha ajustado a lo que pasó. Si no, al salir se devuelve entera.
        boolean[] settled = {false};
        try {
            return transcribe(chat, audio, mimeType, note, reservation, settled, deadline);
        } finally {
            if (!settled[0]) {
                chat.quota.release(reservation);
            }
        }
    }

    /** Con la reserva hecha: turno y transcripción. Ajusta la reserva si hubo algo que cobrar. */
    private WebChatTranscript transcribe(Chat chat, WebChatAudio audio, String mimeType, Note note,
            VoiceQuota.Reservation reservation, boolean[] settled, Instant deadline) {
        if (!takeTurn(chat.turns, deadline)) {
            return note.end(Kind.FAILED, TranscriptionResult.SIN_PLAZO);
        }
        try {
            // La espera de turno puede durar segundos: si el tope del mes se ha cruzado entretanto, ya no se transcribe.
            Optional<VoiceQuota.Denial> closed = chat.quota.stillOpen(reservation);
            if (closed.isPresent()) {
                return closed.get() == VoiceQuota.Denial.TOPE_MES
                        ? note.end(Kind.LIMIT, TranscriptionResult.TOPE_VOZ_MES)
                        : note.end(Kind.FAILED, TranscriptionResult.SIN_RESERVA);
            }
            long start = System.nanoTime();
            note.transcriptionMs = 0L;
            TranscriptionPort.Result result = chat.transcription.transcribe(
                    new AudioClip(audio.bytes(), mimeType, audio.declaredDuration()), deadline);
            note.transcriptionMs = Duration.ofNanos(System.nanoTime() - start).toMillis();
            return switch (result) {
                case TranscriptionPort.Result.Failed failed -> {
                    // Un error claro no se cobra; una llamada que se quedó sin respuesta, puede que sí.
                    if (failed.unansweredAttempts() > 0) {
                        note.charge = chat.quota.settleUnanswered(reservation, failed.unansweredAttempts());
                        settled[0] = true;
                    }
                    yield note.end(Kind.FAILED, switch (failed.failure()) {
                        case ERROR -> TranscriptionResult.TRANSCRIPCION_FALLIDA;
                        case SIN_RESPUESTA -> TranscriptionResult.TRANSCRIPCION_SIN_RESPUESTA;
                        case SIN_PLAZO -> TranscriptionResult.SIN_PLAZO;
                    });
                }
                case TranscriptionPort.Result.Transcribed transcribed -> {
                    Transcript transcript = transcribed.transcript();
                    note.charge = chat.quota.settle(reservation, transcript.billedSeconds(), audio.declaredDuration(),
                            transcribed.unansweredAttempts());
                    settled[0] = true;
                    note.billedSeconds = transcript.billedSeconds();
                    note.language = transcript.language();
                    String text = transcript.text().strip();
                    if (text.length() > chat.audio.maxTranscriptChars()) {
                        text = text.substring(0, chat.audio.maxTranscriptChars()).strip();
                    }
                    yield text.isEmpty() ? note.end(Kind.UNCLEAR, TranscriptionResult.VACIA)
                            : note.end(Kind.HEARD, TranscriptionResult.OK, text);
                }
            };
        } finally {
            chat.turns.release();
        }
    }

    /** Espera el turno como mucho hasta que se acabe el plazo de la petición. */
    private boolean takeTurn(Semaphore turns, Instant deadline) {
        try {
            return turns.tryAcquire(Math.max(0, Duration.between(clock.instant(), deadline).toMillis()),
                    TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private record Chat(WebChatSettings settings, WebChatAudioSettings audio, Business business,
            TranscriptionPort transcription, VoiceQuota quota, Semaphore turns) {
    }

    /** Lo que se va sabiendo de un audio, para su evento transcripcion: se emite una vez, al acabar. */
    private final class Note {

        private final Chat chat;
        private final String ref;
        private Duration duration;
        private Integer bytes;
        private Long transcriptionMs;
        private Integer billedSeconds;
        private String language;
        private TranscriptionResult result;
        /** Lo que ha costado, con la marca de si no llegó a sumarse al mes. */
        private VoiceQuota.Charge charge = VoiceQuota.Charge.NONE;

        private Note(Chat chat, String ref) {
            this.chat = chat;
            this.ref = ref;
        }

        private WebChatTranscript end(Kind kind, TranscriptionResult result) {
            return end(kind, result, "");
        }

        private WebChatTranscript end(Kind kind, TranscriptionResult result, String text) {
            this.result = result;
            try {
                telemetry.record(new VoiceTranscription(chat.settings.business(), ref, result, true, duration,
                        billedSeconds, language, null, transcriptionMs, charge.usdMicros(), charge.notAdded(), bytes,
                        VoiceChannel.WEB));
            } catch (RuntimeException e) {
                log.warn("No se pudo emitir el evento de un audio del chat de la web: {}", SafeErrors.describe(e));
            }
            return new WebChatTranscript(kind, text);
        }
    }
}
