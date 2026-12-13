package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.MediaDownloader;
import com.pablocoviza.assistant.application.port.out.TranscriptionPort;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.TranscriptionResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.VoiceTranscription;
import com.pablocoviza.assistant.domain.audio.OggOpusDuration;
import com.pablocoviza.assistant.domain.model.AudioClip;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.IncomingMessage;
import com.pablocoviza.assistant.domain.model.MediaRef;
import com.pablocoviza.assistant.domain.model.Transcript;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * La etapa de voz de la atención (docs/voz/03-diseno.md, apartado 2, etapa f): de la nota de voz de un cliente a su
 * texto. Mira los topes y reserva (VoiceQuota), coge turno, descarga el audio, lee su duración, lo transcribe, lo
 * suelta y ajusta la reserva y el coste. Nunca lanza: lo que falle vuelve
 * como un rechazo, para que el cliente reciba siempre una respuesta.
 *
 * <p>El audio solo vive en memoria y dentro de listen: al salir, por cualquier camino, sus bytes se borran. Ni el
 * audio, ni el texto, ni el id del medio se escriben en un log ni en un evento. Emite un evento transcripcion por
 * audio, sin el seudónimo del contacto: aquí no se sabe todavía si el audio habla de salud (I10).
 */
public class VoiceNoteService {

    private static final Logger log = LoggerFactory.getLogger(VoiceNoteService.class);

    private final VoiceSettings settings;
    private final MediaDownloader downloader;
    private final TranscriptionPort transcription;
    /** La misma, con castellano y valenciano, para quien ya escribe en valenciano: en una llamada solo caben dos. */
    private final TranscriptionPort transcriptionValencian;
    private final VoiceQuota quota;
    private final AttentionTelemetry telemetry;
    private final Clock clock;
    /** El turno: acota la memoria y las llamadas a la vez a Google. Es de la instancia, no de cada negocio. */
    private final Semaphore turns;

    public VoiceNoteService(VoiceSettings settings, MediaDownloader downloader, TranscriptionPort transcription,
            VoiceQuota quota, AttentionTelemetry telemetry, Clock clock) {
        this(settings, downloader, transcription, transcription, quota, telemetry, clock);
    }

    public VoiceNoteService(VoiceSettings settings, MediaDownloader downloader, TranscriptionPort transcription,
            TranscriptionPort transcriptionValencian, VoiceQuota quota, AttentionTelemetry telemetry, Clock clock) {
        this.settings = settings;
        this.downloader = downloader;
        this.transcription = transcription;
        this.transcriptionValencian = transcriptionValencian;
        this.quota = quota;
        this.telemetry = telemetry;
        this.clock = clock;
        this.turns = new Semaphore(settings.limits().maxConcurrent(), true);
    }

    /**
     * Lo que salió de escuchar una nota. unansweredAttempts: llamadas a la transcripción que pueden haberse cobrado.
     * voiceCostUsdMicros: lo que ha costado, en micro-dólares, para el evento de la atención.
     */
    public sealed interface Outcome {

        int unansweredAttempts();

        BigDecimal voiceCostUsdMicros();

        /** Transcrita. text: lo que dijo el cliente, ya cortado; vacío si no se entendió nada. */
        record Heard(String text, String language, int billedSeconds, Duration duration, int unansweredAttempts,
                BigDecimal voiceCostUsdMicros) implements Outcome {

            /** El texto no se imprime. */
            @Override
            public String toString() {
                return "Heard[" + text.length() + " caracteres, " + language + ", " + billedSeconds + " s]";
            }
        }

        record Rejected(Rejection rejection, int unansweredAttempts, BigDecimal voiceCostUsdMicros) implements Outcome {

            public Rejected(Rejection rejection, int unansweredAttempts) {
                this(rejection, unansweredAttempts, BigDecimal.ZERO);
            }
        }
    }

    /**
     * Por qué no hay texto, tal como lo ve el cliente. NO_ADMITIDO: no es un formato que se escuche. FALLIDO: no se
     * pudo descargar o transcribir. LARGO: dura o pesa más del tope. TOPE_MES: el negocio ha pasado su tope mensual de
     * voz. TOPE_CONTACTO: el contacto, su audio del día. TOPE_DEMO: la demo, sus notas del día. SIN_RESERVA: el almacén
     * de los topes no responde.
     */
    public enum Rejection { NO_ADMITIDO, FALLIDO, LARGO, TOPE_MES, TOPE_CONTACTO, TOPE_DEMO, SIN_RESERVA }

    /**
     * contact: el seudónimo del contacto, para su tope de audio del día. messageRef: la referencia del mensaje, para el
     * evento. demo: si el contacto se atiende como una demo, que tiene topes más cortos.
     */
    public Outcome listen(Business business, ContactPseudonym contact, IncomingMessage message, String messageRef,
            boolean demo) {
        return listen(business, contact, message, messageRef, demo, false);
    }

    /**
     * valencian: si lo último que escribió o dijo el contacto estaba en valenciano. Entonces la nota se escucha con
     * castellano y valenciano; si no, con la pareja principal (castellano e inglés).
     */
    public Outcome listen(Business business, ContactPseudonym contact, IncomingMessage message, String messageRef,
            boolean demo, boolean valencian) {
        Note note = new Note(business, messageRef, message.media() != null && message.media().voice(),
                valencian ? transcriptionValencian : transcription);
        try {
            return listen(business, contact, message, demo, note);
        } catch (RuntimeException e) {
            // Los puertos no lanzan; si algo lo hace, el cliente recibe su respuesta igual.
            log.error("La etapa de voz ha fallado para el mensaje {}: {}", messageRef, SafeErrors.describe(e));
            return note.rejected(Rejection.FALLIDO, note.transcriptionMs == null ? TranscriptionResult.DESCARGA_FALLIDA
                    : TranscriptionResult.TRANSCRIPCION_FALLIDA);
        }
    }

    private Outcome listen(Business business, ContactPseudonym contact, IncomingMessage message, boolean demo, Note note) {
        MediaRef media = message.media();
        if (message.mediaFailed() || media == null) {
            return note.rejected(Rejection.FALLIDO, TranscriptionResult.DESCARGA_FALLIDA);
        }
        if (!media.mimeType().startsWith("audio/ogg")) {
            return note.rejected(Rejection.NO_ADMITIDO, TranscriptionResult.FORMATO);
        }
        // Los topes, antes de descargar nada: el del mes se mira y los del contacto y la demo se reservan.
        VoiceQuota.Reservation reservation;
        switch (quota.admit(business, contact, demo)) {
            case VoiceQuota.Admission.Denied denied -> {
                return switch (denied.why()) {
                    case TOPE_MES -> note.rejected(Rejection.TOPE_MES, TranscriptionResult.TOPE_VOZ_MES);
                    case TOPE_CONTACTO -> note.rejected(Rejection.TOPE_CONTACTO, TranscriptionResult.TOPE_CONTACTO);
                    case TOPE_DEMO -> note.rejected(Rejection.TOPE_DEMO, TranscriptionResult.TOPE_DEMO);
                    case SIN_RESERVA -> note.rejected(Rejection.SIN_RESERVA, TranscriptionResult.SIN_RESERVA);
                };
            }
            case VoiceQuota.Admission.Reserved reserved -> reservation = reserved.reservation();
        }
        // settled: la reserva ya se ha ajustado a lo que pasó. Si no, al salir se devuelve entera.
        boolean[] settled = {false};
        try {
            return transcribe(business, media, demo, note, reservation, settled);
        } finally {
            if (!settled[0]) {
                quota.release(reservation);
            }
        }
    }

    /** Con la reserva hecha: turno, descarga, duración y transcripción. Ajusta la reserva si hubo algo que cobrar. */
    private Outcome transcribe(Business business, MediaRef media, boolean demo, Note note,
            VoiceQuota.Reservation reservation, boolean[] settled) {
        Instant deadline = clock.instant().plus(settings.limits().stageDeadline());
        if (!takeTurn(deadline)) {
            return note.rejected(Rejection.FALLIDO, TranscriptionResult.SIN_PLAZO);
        }
        byte[] bytes = null;
        try {
            // La espera de turno puede durar segundos: si el tope del mes se ha cruzado entretanto, ya no se descarga.
            Optional<VoiceQuota.Denial> closed = quota.stillOpen(reservation);
            if (closed.isPresent()) {
                return closed.get() == VoiceQuota.Denial.TOPE_MES
                        ? note.rejected(Rejection.TOPE_MES, TranscriptionResult.TOPE_VOZ_MES)
                        : note.rejected(Rejection.SIN_RESERVA, TranscriptionResult.SIN_RESERVA);
            }
            long downloadStart = System.nanoTime();
            MediaDownloader.Result downloaded = downloader.download(business, media, deadline);
            note.downloadMs = elapsedMs(downloadStart);
            switch (downloaded) {
                case MediaDownloader.Result.TooLarge tooLarge -> {
                    return note.rejected(Rejection.LARGO, TranscriptionResult.DEMASIADO_GRANDE);
                }
                case MediaDownloader.Result.Failed failed -> {
                    return note.rejected(Rejection.FALLIDO, failed.failure() == MediaDownloader.Failure.SIN_PLAZO
                            ? TranscriptionResult.SIN_PLAZO : TranscriptionResult.DESCARGA_FALLIDA);
                }
                case MediaDownloader.Result.Downloaded audio -> bytes = audio.bytes();
            }
            note.bytes = bytes.length;
            Optional<Duration> duration = OggOpusDuration.of(bytes);
            if (duration.isEmpty()) {
                return note.rejected(Rejection.FALLIDO, TranscriptionResult.FORMATO);
            }
            note.duration = duration.get();
            Duration max = demo ? settings.limits().maxNoteDemo() : settings.limits().maxNote();
            if (duration.get().compareTo(max) > 0) {
                return note.rejected(Rejection.LARGO, TranscriptionResult.DEMASIADO_LARGO);
            }
            // Con qué pareja de idiomas se escucha: sin esto, un audio dado por otro idioma no se puede explicar.
            log.info("Nota de voz del mensaje {}: se escucha con la pareja {}", note.messageRef,
                    note.transcription == transcriptionValencian && transcriptionValencian != transcription
                            ? "valenciano" : "principal");
            long transcriptionStart = System.nanoTime();
            note.transcriptionMs = 0L;
            TranscriptionPort.Result result = note.transcription.transcribe(
                    new AudioClip(bytes, media.mimeType(), duration.get()), deadline);
            note.transcriptionMs = elapsedMs(transcriptionStart);
            note.unanswered = result.unansweredAttempts();
            return switch (result) {
                case TranscriptionPort.Result.Failed failed -> {
                    // Un error claro no se cobra; una llamada que se quedó sin respuesta, puede que sí.
                    if (failed.unansweredAttempts() > 0) {
                        note.charge = quota.settleUnanswered(reservation, failed.unansweredAttempts());
                        settled[0] = true;
                    }
                    yield note.rejected(Rejection.FALLIDO, switch (failed.failure()) {
                        case ERROR -> TranscriptionResult.TRANSCRIPCION_FALLIDA;
                        case SIN_RESPUESTA -> TranscriptionResult.TRANSCRIPCION_SIN_RESPUESTA;
                        case SIN_PLAZO -> TranscriptionResult.SIN_PLAZO;
                    });
                }
                case TranscriptionPort.Result.Transcribed transcribed -> {
                    note.charge = quota.settle(reservation, transcribed.transcript().billedSeconds(), duration.get(),
                            transcribed.unansweredAttempts());
                    settled[0] = true;
                    yield note.heard(transcribed.transcript(), settings.limits().maxTranscriptChars());
                }
            };
        } finally {
            turns.release();
            // El audio se suelta aquí, pase lo que pase: nada lo guarda fuera de este método.
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
        }
    }

    /** Espera el turno como mucho hasta que se acabe el plazo de la etapa. */
    private boolean takeTurn(Instant deadline) {
        try {
            return turns.tryAcquire(Math.max(0, Duration.between(clock.instant(), deadline).toMillis()), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static long elapsedMs(long startNanos) {
        return Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
    }

    /** Lo que se va sabiendo de una nota, para su evento transcripcion: se emite una vez, al acabar. */
    private final class Note {

        private final Business business;
        private final String messageRef;
        private final boolean voiceNote;
        private final TranscriptionPort transcription;
        private Duration duration;
        private Long downloadMs;
        private Long transcriptionMs;
        private Integer bytes;
        private int unanswered;
        /** Lo que ha costado, con la marca de si no llegó a sumarse al mes. */
        private VoiceQuota.Charge charge = VoiceQuota.Charge.NONE;

        private Note(Business business, String messageRef, boolean voiceNote, TranscriptionPort transcription) {
            this.business = business;
            this.messageRef = messageRef;
            this.voiceNote = voiceNote;
            this.transcription = transcription;
        }

        private Outcome rejected(Rejection rejection, TranscriptionResult result) {
            record(result, null, null);
            return new Outcome.Rejected(rejection, unanswered, charge.usdMicros());
        }

        private Outcome heard(Transcript transcript, int maxChars) {
            String text = transcript.text().strip();
            if (text.length() > maxChars) {
                text = text.substring(0, maxChars);
            }
            record(text.isEmpty() ? TranscriptionResult.VACIA : TranscriptionResult.OK, transcript.billedSeconds(),
                    transcript.language());
            return new Outcome.Heard(text, transcript.language(), transcript.billedSeconds(), duration, unanswered,
                    charge.usdMicros());
        }

        private void record(TranscriptionResult result, Integer billedSeconds, String language) {
            telemetry.record(new VoiceTranscription(business.id(), messageRef, result, voiceNote, duration, billedSeconds,
                    language, downloadMs, transcriptionMs, charge.usdMicros(), charge.notAdded(), bytes));
        }
    }
}
