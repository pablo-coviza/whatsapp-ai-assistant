package com.pablocoviza.assistant.domain.model;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Lo que el asistente manda al cliente: un texto, unos botones de respuesta o una lista. Los límites son
 * los de la documentación de Meta de los mensajes interactivos (leída el 21/10/2026): pasarse de uno hace
 * que Meta rechace el envío, así que se comprueba al construir el mensaje.
 */
public sealed interface OutgoingMessage {

    String body();

    /** El mismo mensaje con texto delante del cuerpo (el aviso de IA). */
    OutgoingMessage withPrefix(String prefix);

    record Text(String body) implements OutgoingMessage {

        public Text {
            Objects.requireNonNull(body, "body");
        }

        @Override
        public Text withPrefix(String prefix) {
            return new Text(prefix + body);
        }
    }

    /** Botones de respuesta: de 1 a 3, título de 20 caracteres, id de 256, cuerpo de 1.024. */
    record Buttons(String body, List<Button> buttons) implements OutgoingMessage {

        public static final int MAX_BODY = 1024;
        public static final int MAX_BUTTONS = 3;

        public Buttons {
            Objects.requireNonNull(body, "body");
            buttons = List.copyOf(buttons);
            check(!body.isBlank() && body.length() <= MAX_BODY, "cuerpo de los botones de 1 a 1.024 caracteres");
            check(!buttons.isEmpty() && buttons.size() <= MAX_BUTTONS, "de 1 a 3 botones");
            unique(buttons.stream().map(Button::id).toList(), "ids de botón repetidos");
            unique(buttons.stream().map(Button::title).toList(), "títulos de botón repetidos");
        }

        @Override
        public Buttons withPrefix(String prefix) {
            return new Buttons(prefix + body, buttons);
        }
    }

    record Button(String id, String title) {

        public static final int MAX_ID = 256;
        public static final int MAX_TITLE = 20;

        public Button {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            check(!id.isEmpty() && id.length() <= MAX_ID, "id de botón de 1 a 256 caracteres");
            check(!title.isBlank() && title.length() <= MAX_TITLE, "título de botón de 1 a 20 caracteres: " + title);
        }
    }

    /**
     * Lista: cuerpo de 4.096, botón de 20, una sección con título de 24 y de 1 a 10 filas (título de 24,
     * descripción de 72 e id de 200).
     */
    record ListMenu(String body, String button, String section, List<Row> rows) implements OutgoingMessage {

        public static final int MAX_BODY = 4096;
        public static final int MAX_BUTTON = 20;
        public static final int MAX_SECTION = 24;
        public static final int MAX_ROWS = 10;

        public ListMenu {
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(button, "button");
            Objects.requireNonNull(section, "section");
            rows = List.copyOf(rows);
            check(!body.isBlank() && body.length() <= MAX_BODY, "cuerpo de la lista de 1 a 4.096 caracteres");
            check(!button.isBlank() && button.length() <= MAX_BUTTON, "botón de la lista de 1 a 20 caracteres");
            check(!section.isBlank() && section.length() <= MAX_SECTION, "sección de 1 a 24 caracteres");
            check(!rows.isEmpty() && rows.size() <= MAX_ROWS, "de 1 a 10 filas");
            unique(rows.stream().map(Row::id).toList(), "ids de fila repetidos");
        }

        @Override
        public ListMenu withPrefix(String prefix) {
            return new ListMenu(prefix + body, button, section, rows);
        }
    }

    /** description puede ser null. */
    record Row(String id, String title, String description) {

        public static final int MAX_ID = 200;
        public static final int MAX_TITLE = 24;
        public static final int MAX_DESCRIPTION = 72;

        public Row {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(title, "title");
            check(!id.isEmpty() && id.length() <= MAX_ID, "id de fila de 1 a 200 caracteres");
            check(!title.isBlank() && title.length() <= MAX_TITLE, "título de fila de 1 a 24 caracteres: " + title);
            check(description == null || description.length() <= MAX_DESCRIPTION,
                    "descripción de fila de 72 caracteres como mucho: " + description);
        }
    }

    private static void check(boolean condition, String rule) {
        if (!condition) {
            throw new IllegalArgumentException("Mensaje de WhatsApp fuera de los límites de Meta: " + rule);
        }
    }

    private static void unique(List<String> values, String rule) {
        Set<String> seen = new HashSet<>();
        for (String value : values) {
            check(seen.add(value), rule);
        }
    }
}
