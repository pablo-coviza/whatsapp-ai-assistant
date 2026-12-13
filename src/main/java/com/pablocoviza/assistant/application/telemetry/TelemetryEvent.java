package com.pablocoviza.assistant.application.telemetry;

import com.pablocoviza.assistant.domain.model.AccountKind;
import com.pablocoviza.assistant.domain.model.AiStopReason;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.DeliveryStatus;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.TokenUsage;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * Los eventos v1 de docs/eventos-v1.md, sin texto ni teléfonos: contactos por
 * seudónimo y mensajes por referencia. Los campos que pueden faltar van a
 * null. El adaptador los escribe con los nombres de los JSON Schema.
 */
public sealed interface TelemetryEvent {

    /** Valor tal como va en el JSON: el nombre del enum en minúsculas. */
    interface Wire {
        default String wire() {
            return ((Enum<?>) this).name().toLowerCase();
        }
    }

    record Webhook(WebhookResult result, Long bytes, int messages, int statuses) implements TelemetryEvent {
    }

    enum WebhookResult implements Wire { OK, SIN_FIRMA, DEMASIADO_GRANDE, FIRMA_INVALIDA, JSON_INVALIDO }

    record MessageReceived(
            BusinessId business, ContactPseudonym contact, String messageRef, MessageKind kind, int characters,
            Instant sentAt, Long webhookDelayMs, boolean duplicate) implements TelemetryEvent {
    }

    enum MessageKind implements Wire { TEXTO, AUDIO, INTERACTIVO, IMAGEN, OTRO }

    record AiAttempt(
            BusinessId business, String messageRef, String provider, String requestedModel, String servedModel,
            int link, int attempt, AttemptResult result, AiStopReason stopReason, long latencyMs, TokenUsage tokens,
            BigDecimal costUsdMicros, int maxTokens, String effort, String reasoning) implements TelemetryEvent {
    }

    enum AttemptResult implements Wire {
        OK, TIMEOUT, LIMITE, ERROR_SERVIDOR, ERROR_CLIENTE, RECHAZO, VACIA, MAX_TOKENS, CIRCUITO_ABIERTO, ERROR
    }

    /**
     * guardBlocks y guardRule: cuántas respuestas de la IA paró el validador (ReplyGuard) en este mensaje y la
     * última regla que rompieron; 0 y null si no paró ninguna. Solo van en el esquema v5. origin y
     * voiceCostUsdMicros (esquema v10): si el mensaje entró en la etapa de voz y lo que costó transcribirlo, aparte
     * del coste de la IA.
     */
    record Attention(
            BusinessId business, ContactPseudonym contact, String messageRef, Outcome outcome, Reason reason,
            Integer link, String provider, ReplyMode mode, int aiAttempts, Long latencyMs,
            BigDecimal aiCostUsdMicros, Long monthReplies, boolean aiNotice, String errorClass, int guardBlocks,
            GuardRule guardRule, Origin origin, BigDecimal voiceCostUsdMicros) implements TelemetryEvent {

        public Attention {
            origin = origin == null ? Origin.TEXTO : origin;
            voiceCostUsdMicros = voiceCostUsdMicros == null ? BigDecimal.ZERO : voiceCostUsdMicros;
        }

        /** Un mensaje que no entró en la etapa de voz: lo escrito, un botón o un audio con la voz apagada. */
        public Attention(
                BusinessId business, ContactPseudonym contact, String messageRef, Outcome outcome, Reason reason,
                Integer link, String provider, ReplyMode mode, int aiAttempts, Long latencyMs,
                BigDecimal aiCostUsdMicros, Long monthReplies, boolean aiNotice, String errorClass, int guardBlocks,
                GuardRule guardRule) {
            this(business, contact, messageRef, outcome, reason, link, provider, mode, aiAttempts, latencyMs,
                    aiCostUsdMicros, monthReplies, aiNotice, errorClass, guardBlocks, guardRule, Origin.TEXTO, BigDecimal.ZERO);
        }
    }

    /**
     * De dónde vino lo que se atendió (atencion v10): audio si el mensaje era un audio y la voz estaba encendida para
     * ese negocio, se transcribiera o no; texto en todo lo demás.
     */
    enum Origin implements Wire { TEXTO, AUDIO }

    /** La regla del validador (ReplyGuard.Rule) que paró una respuesta, tal como va en el evento. */
    enum GuardRule implements Wire { IMPORTE, ENLACE, TELEFONO }

    enum Outcome implements Wire { RESPONDIDO, FIJA, TRASPASO, SILENCIADO, IGNORADO }

    enum Reason implements Wire {
        IA, IA_CAIDA, TIPO_NO_SOPORTADO, FUERA_DE_VENTANA, SIN_TIMESTAMP, LIMITE_DIARIO, PRESUPUESTO_AGOTADO,
        DUPLICADO, NUMERO_NO_REGISTRADO, ERROR,
        /** Solo existe en atencion v2: el negocio está contestando a mano a ese contacto. */
        PAUSA_NEGOCIO,
        /** Solo existe en atencion v3: lo atiende la cita (menús, propuesta o su confirmación), sin la IA. */
        CITA,
        /** Solo existe en atencion v4: el cliente pide una persona (PERSONA); se le contesta con el texto fijo y se calla. */
        PERSONA,
        /** Solo existe en atencion v5: la IA no lo sabe ([NO_SE]); se contesta la respuesta prudente y se calla. */
        NO_SABE,
        /** Solo existe en atencion v5: el validador paró la respuesta de la IA dos veces; respuesta prudente y se calla. */
        VALIDADOR,
        /**
         * Solo existen en atencion v6: una queja, malas formas o un tema de salud pasan al negocio con su texto fijo. En
         * salud el evento no lleva el seudónimo del contacto (I10).
         */
        QUEJA, INSULTO, SALUD,
        /** Solo existe en atencion v7: la agenda ha fallado al atender una cita; respuesta fija y aviso al negocio. */
        AGENDA_CAIDA,
        /** Solo existen en atencion v8: el negocio excluyó al contacto, o tiene callado al asistente, desde su panel. */
        EXCLUIDO, CALLADO,
        /**
         * Solo existe en atencion v9: el número del negocio se ha desconectado de la plataforma (account_update de
         * Meta) y el asistente se calla hasta que se reconecte.
         */
        NUMERO_DESCONECTADO,
        /** Solo existe en atencion v9: un negocio interesado ha activado su demo con un código y recibe el saludo fijo. */
        DEMO_SALUDO,
        /**
         * Solo existe en atencion v10: Meta no pudo descargar un medio que no es un audio (error 131052) y, con la voz
         * encendida, se le dice al cliente con un texto fijo.
         */
        MEDIO_FALLIDO,
        /**
         * Solo existen en atencion v10, con una nota de voz (docs/voz/03-diseno.md, apartado 5). AUDIO_NO_ADMITIDO: no
         * es OGG con Opus. AUDIO_TOPE: un tope de voz. AUDIO_FALLIDO: no se pudo descargar o transcribir. AUDIO_LARGO:
         * dura o pesa más del tope. AUDIO_VACIO y AUDIO_NO_SABE: no se entendió, o la IA no lo sabe, y se le pide que
         * lo escriba. AUDIO_REPETIDO: otro audio no entendido justo después de pedírselo; silencio. AUDIO_BAJA: pidió
         * la baja de los recordatorios en un audio.
         */
        AUDIO_NO_ADMITIDO, AUDIO_TOPE, AUDIO_FALLIDO, AUDIO_LARGO, AUDIO_VACIO, AUDIO_NO_SABE, AUDIO_REPETIDO, AUDIO_BAJA
    }

    enum ReplyMode implements Wire { NORMAL, CORTO }

    /**
     * Un mensaje del chat de la web (chat_web v1). conversation: seudónimo de la conversación. characters y
     * historyTurns: longitudes, nunca el texto.
     */
    /** guardBlocks y guardRule: como en Attention; solo van en el esquema v2. */
    record WebChat(
            BusinessId business, ContactPseudonym conversation, String messageRef, WebChatOutcome outcome,
            WebChatReason reason, Integer link, String provider, ReplyMode mode, int aiAttempts, int characters,
            int historyTurns, long latencyMs, BigDecimal aiCostUsdMicros, String errorClass, int guardBlocks,
            GuardRule guardRule) implements TelemetryEvent {
    }

    enum WebChatOutcome implements Wire { RESPONDIDO, FIJA, LIMITE, ERROR }

    enum WebChatReason implements Wire {
        IA, IA_CAIDA, PRESUPUESTO_AGOTADO, LIMITE_CONVERSACION, LIMITE_IP, LIMITE_DIA, ERROR,
        /**
         * Solo existe en chat_web v2: el validador paró la respuesta de la IA dos veces, o una y la regeneración falló o
         * no cabía en el plazo; sale la respuesta fija.
         */
        VALIDADOR
    }

    record WhatsAppSend(
            BusinessId business, ContactPseudonym contact, String messageRef, String outgoingRef, SendKind kind,
            SendReason reason, SendResult result, Integer metaErrorCode, long latencyMs, boolean withinWindow)
            implements TelemetryEvent {
    }

    enum SendKind implements Wire { TEXTO, PLANTILLA, BOTONES, LISTA, AUDIO }

    /**
     * CITA solo existe en whatsapp_envio v2: un mensaje de la cita (menú, resumen o «Hecho»). FIJA_PERSONA solo en v3:
     * el texto fijo a quien pide una persona. FIJA_TRASPASO solo en v5: el texto fijo de los demás traspasos (queja,
     * malas formas o salud), sin decir cuál, para que el envío no una al contacto con el motivo.
     */
    enum SendReason implements Wire {
        IA, FIJA_IA_CAIDA, FIJA_TIPO_NO_SOPORTADO, FIJA_PRESUPUESTO, CITA, FIJA_PERSONA,
        /** Solo existen en whatsapp_envio v4: la respuesta prudente, porque la IA no lo sabe o el validador la paró. */
        FIJA_NO_SABE, FIJA_VALIDADOR,
        /** Solo existe en whatsapp_envio v5: el texto fijo de una queja, malas formas o salud, sin decir cuál. */
        FIJA_TRASPASO,
        /** Solo existe en whatsapp_envio v6: la respuesta fija porque la agenda ha fallado. */
        FIJA_AGENDA_CAIDA,
        /** Solo existe en whatsapp_envio v7: el saludo fijo de la demo. */
        FIJA_DEMO,
        /** Solo existe en whatsapp_envio v9: el texto fijo de un medio que Meta no pudo descargar. */
        FIJA_MEDIO_FALLIDO,
        /** Solo existen en whatsapp_envio v9: los textos fijos de una nota de voz, uno por motivo de atencion. */
        FIJA_AUDIO_NO_ADMITIDO, FIJA_AUDIO_TOPE, FIJA_AUDIO_FALLIDO, FIJA_AUDIO_LARGO, FIJA_AUDIO_VACIO,
        FIJA_AUDIO_NO_SABE, FIJA_AUDIO_BAJA
    }

    enum SendResult implements Wire { ACEPTADO, ERROR_CLIENTE, ERROR_SERVIDOR, TIMEOUT, ERROR }

    record QuotaCrossed(
            BusinessId business, ContactPseudonym contact, QuotaKind kind, BigDecimal value, BigDecimal threshold,
            QuotaUnit unit) implements TelemetryEvent {
    }

    /**
     * AUDIO_CONTACTO_DIARIO: los segundos de audio de un contacto en el día. VOZ_80 y VOZ_100: el tope mensual de voz
     * del negocio. NOTAS_DEMO: las notas de voz de una demo en el día. Los cuatro son de las notas de voz
     * (docs/voz/03-diseno.md, 3.13) y van en la versión 2 del evento.
     */
    enum QuotaKind implements Wire {
        CONTACTO_DIARIO, PRESUPUESTO_80, PRESUPUESTO_100, PRESUPUESTO_CORTE, AUDIO_CONTACTO_DIARIO, VOZ_80, VOZ_100, NOTAS_DEMO
    }

    enum QuotaUnit implements Wire { MENSAJES, EUR, SEGUNDOS, NOTAS }

    /** state: el de Meta. category y priceType: pricing normalizado, null si no venía. */
    record WhatsAppStatus(
            BusinessId business, String outgoingRef, DeliveryStatus.State state, Instant metaTs, Integer metaErrorCode,
            Boolean billable, PriceCategory category, PriceType priceType) implements TelemetryEvent {
    }

    enum PriceCategory implements Wire { SERVICE, UTILITY, MARKETING, AUTHENTICATION, OTRO }

    enum PriceType implements Wire { REGULAR, FREE_CUSTOMER_SERVICE, FREE_ENTRY_POINT, OTRO }

    /**
     * El asistente se aparta de un chat porque el negocio contesta a mano. ref: la del eco (tipos eco_*)
     * o la del mensaje del cliente que no se contesta (mensaje_silenciado). until: fin de la pausa, o
     * null si no hay (eco_propio y eco_sin_efecto).
     */
    record BusinessPause(
            BusinessId business, ContactPseudonym contact, String messageRef, PauseKind kind, Instant until)
            implements TelemetryEvent {
    }

    /**
     * eco_pausa: un mensaje del negocio desde su app empieza o alarga la pausa. eco_propio: el eco es de un
     * mensaje que mandó el propio asistente y no pausa. eco_sin_efecto: silencio configurado a cero, o la
     * pausa ya había pasado cuando llegó el eco. mensaje_silenciado: un mensaje del cliente que no se contesta.
     */
    enum PauseKind implements Wire { ECO_PAUSA, ECO_PROPIO, ECO_SIN_EFECTO, MENSAJE_SILENCIADO }

    /**
     * Un paso de la cita (docs/agenda-citas.md, sección 8). service: id opaco de la ficha (s01), o null.
     * leadMinutes: en una cita hecha, los minutos que faltan para que empiece; null en lo demás. understood: qué
     * entendió el código de la frase del cliente, o null si el paso no viene de un texto. Ni horas, ni ids de
     * citas o propuestas.
     */
    record Booking(
            BusinessId business, ContactPseudonym contact, String messageRef, BookingStep step, BookingAction action,
            String service, BookingEntry entry, Integer leadMinutes, BookingUnderstood understood) implements TelemetryEvent {

        public Booking(BusinessId business, ContactPseudonym contact, String messageRef, BookingStep step,
                BookingAction action, String service, BookingEntry entry, Integer leadMinutes) {
            this(business, contact, messageRef, step, action, service, entry, leadMinutes, null);
        }
    }

    /** Si entendió un servicio de la ficha, un día y una hora o franja (docs/agenda-citas.md, 13). */
    record BookingUnderstood(boolean service, boolean day, boolean time) {
    }

    /**
     * menu, servicios, dias, horas y mis_citas: listas o botones enviados. sugerencia: los huecos más cerca de lo
     * que pidió, en botones. propuesta: resumen con el botón de confirmar. reenvio: el resumen otra vez porque el
     * cliente escribió «sí». detalle: una cita con sus botones. hecha: efecto escrito y releído. El resto, por qué
     * no se hizo nada.
     */
    /** ASISTE y PERMISO solo existen en cita v3: «Allí estaré» en el recordatorio y la respuesta al permiso. */
    enum BookingStep implements Wire {
        MENU, SERVICIOS, DIAS, HORAS, SUGERENCIA, PROPUESTA, REENVIO, MIS_CITAS, DETALLE, DESCARTADA, HECHA,
        HUECO_OCUPADO, CADUCADA, DUPLICADA, SIN_VERIFICAR, NO_VALIDA, LIMITE_CITAS, LIMITE_ACCIONES, SIN_HUECOS,
        ASISTE, PERMISO
    }

    enum BookingAction implements Wire { RESERVAR, CAMBIAR, CANCELAR }

    /**
     * texto: palabras de cita. boton y lista: una pulsación. guarda_ia: la IA afirmó una cita y se cambió. plantilla
     * (solo en cita v3): el botón de un recordatorio enviado con plantilla.
     */
    enum BookingEntry implements Wire { TEXTO, BOTON, LISTA, GUARDA_IA, PLANTILLA }

    /**
     * Un recordatorio de cita enviado o fallido (recordatorio v1, docs/recordatorios.md): por qué vía (mensaje
     * libre con la ventana abierta, o plantilla), cómo acabó, el código de Meta si falló y cuánto faltaba para la
     * cita. Sin ids de citas ni horas.
     */
    record Reminder(BusinessId business, ContactPseudonym contact, ReminderVia via, ReminderResult result,
            Integer metaErrorCode, int leadMinutes) implements TelemetryEvent {
    }

    enum ReminderVia implements Wire { LIBRE, PLANTILLA }

    /**
     * Una acción en el panel del negocio (panel v1, docs/panel-negocio.md): qué y cómo acabó. business es null cuando
     * se pide un enlace con un correo que no es de ningún negocio. Sin ids, correos ni teléfonos.
     */
    record Panel(BusinessId business, PanelAction action, PanelResult result) implements TelemetryEvent {
    }

    enum PanelAction implements Wire {
        ENLACE_PEDIDO, ENLACE_ENVIADO, SESION, BLOQUEO, DESBLOQUEO, CALLAR, REACTIVAR, EXCLUIR, READMITIR, RESPUESTA,
        APRENDIDA, OLVIDADA
    }

    enum PanelResult implements Wire { OK, RECHAZADO, CADUCADO, USADO, LIMITE, VENTANA_CERRADA, ERROR }

    enum ReminderResult implements Wire { ENVIADO, ERROR }

    /**
     * Un aviso al negocio por correo (aviso_negocio v1): si ha salido o ha fallado. kind es BusinessNotice.kind, una
     * constante del código. Sin correo, texto ni contacto.
     */
    record NoticeEmailed(BusinessId business, String kind, NoticeEmailResult result) implements TelemetryEvent {
    }

    enum NoticeEmailResult implements Wire { ENVIADO, ERROR }

    record CircuitChanged(String dependency, CircuitState from, CircuitState to) implements TelemetryEvent {
    }

    enum CircuitState implements Wire { CERRADO, ABIERTO, SEMIABIERTO, DESACTIVADO, SOLO_METRICAS, FORZADO_ABIERTO }

    /**
     * Un paso del alta de un negocio con Embedded Signup (alta v1): comprobar la invitación al abrir la página o el
     * canje entero. business: el de la invitación, o null si no vale. registered: en un canje bien, si el número
     * quedó registrado; metaErrorCode: el código de Meta del paso que falló (o del registro, si fue lo único).
     */
    record Signup(BusinessId business, SignupStep step, SignupResult result, Boolean registered, Integer metaErrorCode,
            long latencyMs) implements TelemetryEvent {
    }

    /** VENTANA solo existe en alta v2: la ventana de Meta del alta se cerró en el navegador y la página lo avisa. */
    enum SignupStep implements Wire { COMPROBAR, CANJE, VENTANA }

    /**
     * Solo existen en alta v2: CANCELADO (el negocio cerró la ventana de Meta), ERROR_META (Meta no dejó seguir, con su
     * código) y NUMERO_DE_OTRO_NEGOCIO (el número elegido ya es de otro negocio dado de alta; paso canje).
     */
    enum SignupResult implements Wire {
        OK, INVITACION_INVALIDA, INVITACION_CADUCADA, INVITACION_USADA, CANJE_FALLIDO, TOKEN_INVALIDO, TOKEN_DE_OTRA_APP,
        SIN_PERMISOS, WABA_NO_CUADRA, NUMERO_NO_CUADRA, SUSCRIPCION_FALLIDA, GUARDADO_FALLIDO, ERROR,
        CANCELADO, ERROR_META, NUMERO_DE_OTRO_NEGOCIO, EN_CURSO, LIMITE;

        /** El mismo nombre que el problema del caso de uso. */
        public static SignupResult of(com.pablocoviza.assistant.application.port.in.SignupUseCase.Problem problem) {
            return valueOf(problem.name());
        }
    }

    /**
     * Un account_update de Meta sobre la cuenta de WhatsApp de un negocio (whatsapp_cuenta v1, coexistencia). business
     * es null si la cuenta no es de ningún negocio o es de varios. reason e initiatedBy, null si Meta no los dice.
     * Sin ids de Meta ni teléfonos: la cuenta se une a su negocio y solo queda su id.
     */
    record AccountEvent(
            BusinessId business, AccountKind kind, DisconnectReason reason, Initiator initiatedBy,
            AccountResult result) implements TelemetryEvent {
    }

    /**
     * registrado: se anotó la desconexión del número del negocio. reanudado: se anotó la reconexión. sin_negocio: la
     * cuenta no es de ningún negocio. varios_negocios: es de más de uno y no se tocó ninguno. ignorado: el aviso no
     * pedía hacer nada.
     */
    enum AccountResult implements Wire { REGISTRADO, REANUDADO, SIN_NEGOCIO, VARIOS_NEGOCIOS, IGNORADO }

    /**
     * Meta no pudo descargar un medio (medio_fallido v1) y el aviso llegó sin id o sin remitente: no hay a quién
     * contestar. Solo el negocio y el código de Meta: sin contacto ni referencia del mensaje.
     */
    record MediaFailed(BusinessId business, int metaErrorCode) implements TelemetryEvent {
    }

    /**
     * Lo que pasó con el audio de un cliente en la etapa de voz (transcripcion v1): si se transcribió o por qué no.
     * Sin el texto, sin el id del medio y sin el seudónimo del contacto (I10): solo la referencia del mensaje.
     * duration: la leída del fichero; billedSeconds, language y los tiempos, null si no se llegó a ese paso.
     * costNotAdded: el coste no pudo sumarse al mes del negocio. channel: por dónde llegó el audio; el de un chat de
     * la web (v2 del esquema) no tiene descarga, y su ref_mensaje es la del audio, no la de un mensaje de WhatsApp.
     */
    record VoiceTranscription(
            BusinessId business, String messageRef, TranscriptionResult result, boolean voiceNote, java.time.Duration duration,
            Integer billedSeconds, String language, Long downloadMs, Long transcriptionMs, BigDecimal costUsdMicros,
            boolean costNotAdded, Integer bytes, VoiceChannel channel) implements TelemetryEvent {

        /** Una nota de voz de WhatsApp. */
        public VoiceTranscription(
                BusinessId business, String messageRef, TranscriptionResult result, boolean voiceNote,
                java.time.Duration duration, Integer billedSeconds, String language, Long downloadMs, Long transcriptionMs,
                BigDecimal costUsdMicros, boolean costNotAdded, Integer bytes) {
            this(business, messageRef, result, voiceNote, duration, billedSeconds, language, downloadMs, transcriptionMs,
                    costUsdMicros, costNotAdded, bytes, VoiceChannel.WHATSAPP);
        }
    }

    /** Por dónde llega un audio: una nota de voz de WhatsApp o el micrófono de un chat de la web. */
    enum VoiceChannel implements Wire { WHATSAPP, WEB }

    /** TOPE_IP y TOPE_DIA solo los da el chat de la web (v2): los audios de una IP y los del chat entero en un día. */
    enum TranscriptionResult implements Wire {
        OK, VACIA, FORMATO, TOPE_VOZ_MES, TOPE_CONTACTO, TOPE_DEMO, SIN_RESERVA, DESCARGA_FALLIDA, DEMASIADO_GRANDE,
        DEMASIADO_LARGO, SIN_PLAZO, TRANSCRIPCION_FALLIDA, TRANSCRIPCION_SIN_RESPUESTA, TOPE_IP, TOPE_DIA
    }
}
