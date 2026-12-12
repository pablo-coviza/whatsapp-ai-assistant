package com.pablocoviza.assistant.domain.model;

import com.pablocoviza.assistant.domain.agenda.AgendaSettings;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Negocio cliente. instructions es el prompt de sistema con sus servicios,
 * precios, horario y enlace de reserva. fallbackReply es la respuesta fija
 * que se manda si fallan todos los modelos. ownerEmail es el correo del
 * negocio para los avisos; sin él, los avisos solo quedan en el log.
 * silenceAfterBusinessReply: cuánto se calla el asistente con un contacto
 * después de que el negocio le conteste a mano desde su app (coexistencia);
 * cero lo desactiva. Sin valor, DEFAULT_SILENCE. agenda: la agenda en la que
 * el asistente reserva, cambia y cancela citas (docs/agenda-citas.md); null si
 * el negocio no reserva por WhatsApp. country: el país del número, código ISO de
 * dos letras (sin él, ES): decide la tarifa de Meta. metaPayer: quién paga esos
 * mensajes (sin él, Pablo, que es lo prudente). hours: el horario de la ficha,
 * para decirle al cliente cuándo le contesta una persona cuando pasa al negocio;
 * null si la ficha no lo trae (entonces vale el de la agenda, si la hay). wabaId: el id de la cuenta de WhatsApp
 * (WABA) de la que cuelga su número, el que Meta pone en cada account_update (coexistencia); null si la ficha no lo
 * trae, y entonces los avisos de su cuenta no se pueden unir a este negocio. whatsappApp: el negocio tiene su número en
 * la app WhatsApp Business (coexistencia) y ve ahí los chats; sin ella (false, lo prudente: la demo pública, un número
 * que cuelga de la cuenta de Pablo) solo puede contestar desde su panel, y los avisos le mandan ahí.
 */
public record Business(
        BusinessId id,
        String name,
        String phoneNumberId,
        String instructions,
        String fallbackReply,
        String ownerEmail,
        Duration silenceAfterBusinessReply,
        AgendaSettings agenda,
        String country,
        MetaPayer metaPayer,
        OpeningHours hours,
        String wabaId,
        boolean whatsappApp) {

    public static final String DEFAULT_COUNTRY = "ES";
    private static final java.util.regex.Pattern COUNTRY = java.util.regex.Pattern.compile("[A-Z]{2}");
    /** Prudente: una conversación a mano rara vez pasa de un día, y cubre una noche entera. */
    public static final Duration DEFAULT_SILENCE = Duration.ofHours(12);
    /** Tope: el aviso de Meta y la caducidad de los datos no tienen sentido con pausas más largas. */
    public static final Duration MAX_SILENCE = Duration.ofDays(7);

    public Business {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(phoneNumberId, "phoneNumberId");
        Objects.requireNonNull(instructions, "instructions");
        Objects.requireNonNull(fallbackReply, "fallbackReply");
        if (ownerEmail != null && ownerEmail.isBlank()) {
            ownerEmail = null;
        }
        if (silenceAfterBusinessReply == null) {
            silenceAfterBusinessReply = DEFAULT_SILENCE;
        }
        if (silenceAfterBusinessReply.isNegative() || silenceAfterBusinessReply.compareTo(MAX_SILENCE) > 0) {
            throw new IllegalArgumentException("El silencio tras la respuesta del negocio " + id.value()
                    + " debe estar entre 0 y " + MAX_SILENCE.toHours() + " horas");
        }
        country = country == null || country.isBlank() ? DEFAULT_COUNTRY : country.strip().toUpperCase(java.util.Locale.ROOT);
        if (!COUNTRY.matcher(country).matches()) {
            throw new IllegalArgumentException("El país del negocio " + id.value() + " debe ser un código ISO de dos letras");
        }
        if (metaPayer == null) {
            metaPayer = MetaPayer.DEFAULT;
        }
        if (wabaId != null && wabaId.isBlank()) {
            wabaId = null;
        }
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail, Duration silenceAfterBusinessReply, AgendaSettings agenda, String country,
            MetaPayer metaPayer, OpeningHours hours, String wabaId) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, silenceAfterBusinessReply, agenda, country,
                metaPayer, hours, wabaId, false);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail, Duration silenceAfterBusinessReply, AgendaSettings agenda, String country,
            MetaPayer metaPayer, OpeningHours hours) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, silenceAfterBusinessReply, agenda, country,
                metaPayer, hours, null);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail, Duration silenceAfterBusinessReply, AgendaSettings agenda, String country,
            MetaPayer metaPayer) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, silenceAfterBusinessReply, agenda, country,
                metaPayer, null);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail, Duration silenceAfterBusinessReply, AgendaSettings agenda) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, silenceAfterBusinessReply, agenda, null, null);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail, Duration silenceAfterBusinessReply) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, silenceAfterBusinessReply, null);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply,
            String ownerEmail) {
        this(id, name, phoneNumberId, instructions, fallbackReply, ownerEmail, null, null);
    }

    public Business(BusinessId id, String name, String phoneNumberId, String instructions, String fallbackReply) {
        this(id, name, phoneNumberId, instructions, fallbackReply, null);
    }

    public Optional<String> ownerEmailAddress() {
        return Optional.ofNullable(ownerEmail);
    }

    public Optional<AgendaSettings> agendaSettings() {
        return Optional.ofNullable(agenda);
    }

    /** El horario con el que se promete una hora de respuesta: el de la ficha o, sin él, el de la agenda. */
    public Optional<OpeningHours> openingHours() {
        if (hours != null) {
            return Optional.of(hours);
        }
        return agendaSettings().map(a -> new OpeningHours(a.hours(), a.closedDates()));
    }
}
