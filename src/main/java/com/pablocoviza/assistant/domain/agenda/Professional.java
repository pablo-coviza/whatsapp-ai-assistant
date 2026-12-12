package com.pablocoviza.assistant.domain.agenda;

import java.util.Objects;
import java.util.Optional;

/**
 * Quien atiende en el negocio: un id opaco y corto (va en los documentos de la agenda) y, si el negocio tiene
 * más de uno, su nombre, que es como lo nombra el cliente («con Marc») y como se le dice en la cita. Un solo
 * profesional sin nombre es el caso de siempre: no se nombra.
 */
public record Professional(String id, String name) {

    public Professional {
        Objects.requireNonNull(id, "id");
        if (!id.matches("[a-z][a-z0-9]{1,7}")) {
            throw new IllegalArgumentException("Id de profesional no válido: " + id);
        }
        name = name == null || name.isBlank() ? null : name.strip();
        if (name != null && name.length() > 30) {
            throw new IllegalArgumentException("El nombre del profesional " + id + " pasa de 30 caracteres");
        }
    }

    public Optional<String> displayName() {
        return Optional.ofNullable(name);
    }

    /** El nombre normalizado, para reconocerlo en la frase del cliente. */
    public Optional<String> term() {
        return displayName().map(PlainText::normalize).filter(t -> !t.isEmpty());
    }
}
