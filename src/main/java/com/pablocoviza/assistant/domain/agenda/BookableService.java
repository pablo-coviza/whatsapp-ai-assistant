package com.pablocoviza.assistant.domain.agenda;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Servicio que se puede reservar, tal como lo pone la ficha del negocio. id es opaco (s01): es lo único
 * del servicio que va en botones y eventos. El nombre va en el título de una fila de WhatsApp, que admite
 * 24 caracteres como mucho. aliases: otras formas de decirlo («corte», «cortarme»), normalizadas con
 * PlainText; el nombre cuenta siempre.
 */
public record BookableService(String id, String name, Duration duration, BigDecimal priceEur, List<String> aliases) {

    public static final int MAX_NAME_LENGTH = 24;
    public static final int MAX_ALIASES = 20;
    public static final int MAX_ALIAS_LENGTH = 40;

    public BookableService(String id, String name, Duration duration, BigDecimal priceEur) {
        this(id, name, duration, priceEur, List.of());
    }

    public BookableService {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(duration, "duration");
        Objects.requireNonNull(priceEur, "priceEur");
        if (!id.matches("[a-z][a-z0-9]{1,7}")) {
            throw new IllegalArgumentException("Id de servicio no válido (minúsculas y números, de 2 a 8): " + id);
        }
        if (name.isBlank() || name.length() > MAX_NAME_LENGTH) {
            throw new IllegalArgumentException("El nombre del servicio " + id + " debe tener de 1 a 24 caracteres");
        }
        if (duration.isNegative() || duration.isZero() || duration.toMinutes() > 8 * 60
                || duration.toSeconds() % 300 != 0) {
            throw new IllegalArgumentException("La duración del servicio " + id + " debe ser múltiplo de 5 min y de 8 h como mucho");
        }
        if (priceEur.signum() < 0 || priceEur.stripTrailingZeros().scale() > 2) {
            throw new IllegalArgumentException("El precio del servicio " + id + " debe ser positivo y con 2 decimales como mucho");
        }
        Objects.requireNonNull(aliases, "aliases");
        if (aliases.size() > MAX_ALIASES) {
            throw new IllegalArgumentException("El servicio " + id + " tiene más de " + MAX_ALIASES + " alias");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String alias : aliases) {
            String plain = PlainText.normalize(Objects.requireNonNull(alias, "alias"));
            if (plain.isEmpty() || plain.length() > MAX_ALIAS_LENGTH) {
                throw new IllegalArgumentException("Alias no válido en el servicio " + id + ": de 1 a 40 letras o números");
            }
            normalized.add(plain);
        }
        aliases = List.copyOf(normalized);
    }

    /** Las formas de nombrarlo que se buscan en un texto: el nombre y los alias, normalizados y sin repetir. */
    public Set<String> terms() {
        Set<String> terms = new LinkedHashSet<>();
        terms.add(PlainText.normalize(name));
        terms.addAll(aliases);
        return terms;
    }
}
