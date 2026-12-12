package com.pablocoviza.assistant.domain.model;

import java.util.Objects;

/**
 * Un aviso al operador (Pablo): lo que ve en su correo (asunto y texto) y lo que queda en el log (negocio y tipo).
 * business es null cuando el aviso no es de un negocio concreto. kind: lista cerrada, en minúsculas y con guiones
 * bajos, para que el log se pueda filtrar. Ni el asunto ni el texto llevan teléfonos ni texto de mensajes.
 */
public record OperatorNotice(BusinessId business, String kind, String subject, String text) {

    public OperatorNotice {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(text, "text");
        if (!kind.matches("[a-z]+(_[a-z]+)*")) {
            throw new IllegalArgumentException("kind no válido: solo minúsculas y guiones bajos");
        }
    }

    /** El presupuesto del mes de un negocio (al 80 %, al 100 % o al tope duro). El asunto no ha cambiado nunca. */
    public static OperatorNotice budget(Business business, String text) {
        return new OperatorNotice(business.id(), "presupuesto", "Presupuesto de " + business.name(), text);
    }

    /** La agenda de un negocio no responde. */
    public static OperatorNotice agendaDown(Business business, String text) {
        return new OperatorNotice(business.id(), "agenda_caida", "La agenda de " + business.name() + " no responde", text);
    }

    /** El chat de la web ha llegado a su tope de mensajes del día; no es de un negocio en concreto. */
    public static OperatorNotice webChatBudget(String text) {
        return new OperatorNotice(null, "tope_chat_web", "Tope del chat de la web", text);
    }

    /** El número de WhatsApp de un negocio se ha desconectado de la plataforma. */
    public static OperatorNotice numberDisconnected(Business business, String text) {
        return new OperatorNotice(business.id(), "numero_desconectado",
                "El WhatsApp de " + business.name() + " se ha desconectado", text);
    }

    /** El número de WhatsApp de un negocio se ha vuelto a conectar. */
    public static OperatorNotice numberReconnected(Business business, String text) {
        return new OperatorNotice(business.id(), "numero_reconectado",
                "El WhatsApp de " + business.name() + " se ha vuelto a conectar", text);
    }

    /** Un account_update de Meta de una cuenta que no es de ningún negocio. */
    public static OperatorNotice accountUnmatched(String text) {
        return new OperatorNotice(null, "cuenta_sin_negocio", "Un account_update de una cuenta sin negocio", text);
    }

    /** Un account_update de Meta de una cuenta que es de más de un negocio de la ficha: no se ha tocado ninguno. */
    public static OperatorNotice accountAmbiguous(String text) {
        return new OperatorNotice(null, "cuenta_varios_negocios", "Un account_update de una cuenta con varios negocios", text);
    }

    /**
     * Un contacto ha abierto la demo de un negocio interesado con su código (docs/demo-por-contacto.md). demo es el
     * negocio virtual «demo-&lt;id&gt;», con el nombre del negocio.
     */
    public static OperatorNotice demoOpened(Business demo, String text) {
        return new OperatorNotice(demo.id(), "demo_abierta", demo.name() + " ha abierto su demo", text);
    }

    /** La ventana de Meta del alta de un negocio ha fallado en el navegador. */
    public static OperatorNotice signupWindow(BusinessId business, String text) {
        return new OperatorNotice(business, "ventana_alta",
                "La ventana de Meta del alta de " + business.value() + " ha fallado", text);
    }
}
