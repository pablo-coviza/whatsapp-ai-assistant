package com.pablocoviza.assistant.domain.model;

/**
 * Aviso al negocio. ownerSubject() y ownerText() son el correo al negocio:
 * sin teléfono ni texto del cliente (decidido por Pablo el 16/10/2026), porque
 * ella ve el chat en su app de WhatsApp. La excepción, decidida por Pablo el
 * 10/11/2026: el extracto de una nota de voz (Excerpt), en el cuerpo. Frases cortas y lo que tiene que
 * hacer, nada más. Para logs y métricas: kind() y pseudonym().
 *
 * <p>Los avisos que dejan una consulta en el panel (la consulta pendiente y el traspaso, menos en salud) mandan al
 * negocio a donde puede contestar (ownerText(AnswerPlace), decidido por Pablo el 20/11/2026): al panel, con su
 * dirección y sin enlace mágico, y a WhatsApp solo si el negocio tiene app. Ningún aviso nombra a Pablo para algo que
 * el negocio puede hacer solo: el correo del negocio puede ser el de Pablo (la demo pública).
 *
 * <p>Los demás tampoco mandan a WhatsApp a un negocio sin app (decidido por Pablo el 21/11/2026): con app dicen lo
 * de siempre (ownerText()); sin ella, ownerText(AnswerPlace) dice qué puede hacer, o que no tiene que hacer nada. El
 * fallo, la IA caída y la cita sin comprobar dejan además una consulta en el panel cuando se puede (inPanel), y
 * entonces el aviso manda ahí; si no se ha podido apuntar, no la promete.
 */
public sealed interface BusinessNotice {

    /** La casilla del panel que guarda una respuesta como aprendida, tal como la ve el negocio (panel.html). */
    String LEARN_LABEL = "Guardarla para la próxima vez";

    /** Hasta cuándo se puede contestar desde el panel: la ventana de 24 h de WhatsApp. */
    String WINDOW = "pasadas 24 horas, WhatsApp ya no deja escribirle";

    /** Lo que acompaña al extracto de una nota de voz en el correo. */
    String EXCERPT_NOTE = "Transcripción automática de una nota de voz. Puede tener errores.";

    /**
     * El texto de un aviso con el extracto de la nota de voz del cliente detrás, si lo hay: solo en el traspaso (menos
     * en salud) y en la consulta pendiente, y solo cuando el mensaje vino de un audio (docs/voz/03-diseno.md, 3.12).
     */
    /**
     * A dónde mandar a un negocio sin app con una consulta apuntada en el panel: la dirección y hasta cuándo se puede
     * contestar. Null si no hay consulta o el entorno no tiene la dirección del panel.
     */
    private static String panelTodo(AnswerPlace place, boolean inPanel, String where, String when) {
        if (!inPanel || !place.hasPanel()) {
            return null;
        }
        return where + "\n" + place.panel() + "\n\n" + when + " hoy: " + WINDOW + ".";
    }

    private static String withExcerpt(String text, Excerpt excerpt) {
        return excerpt == null ? text
                : text + "\n\nLo que dijo en su nota de voz:\n«" + excerpt.text() + "»\n\n" + EXCERPT_NOTE;
    }

    ContactPseudonym pseudonym();

    String kind();

    String ownerSubject();

    String ownerText();

    /**
     * El correo para un negocio que contesta en ese sitio. Solo cambia en los avisos que dejan una consulta en el
     * panel; los demás dicen lo mismo que ownerText().
     */
    default String ownerText(AnswerPlace place) {
        return ownerText();
    }

    /** Ha pasado el límite diario de mensajes: puede ser un bot o un abuso. */
    record ContactOverDailyLimit(ContactPseudonym pseudonym) implements BusinessNotice {

        @Override
        public String kind() {
            return "limite_diario";
        }

        @Override
        public String ownerSubject() {
            return "Alguien ha escrito demasiado hoy en tu WhatsApp";
        }

        @Override
        public String ownerText() {
            return "Un contacto ha pasado el límite de mensajes de hoy.\n\n"
                    + "Puede ser un bot. O alguien con mucho tiempo libre.\n\n"
                    + "El asistente ha dejado de contestarle hasta mañana. Échale un ojo en WhatsApp.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            return place.whatsappApp() ? ownerText()
                    : "Un contacto ha pasado el límite de mensajes de hoy.\n\n"
                            + "Puede ser un bot. O alguien con mucho tiempo libre.\n\n"
                            + "El asistente ha dejado de contestarle hasta mañana. No tienes que hacer nada.";
        }
    }

    /** Llegó fuera de la ventana de respuesta o sin hora legible. */
    record DelayedMessage(ContactPseudonym pseudonym) implements BusinessNotice {

        @Override
        public String kind() {
            return "retraso";
        }

        @Override
        public String ownerSubject() {
            return "Tienes un mensaje de WhatsApp sin contestar";
        }

        @Override
        public String ownerText() {
            return "Ha llegado un mensaje con mucho retraso.\n\n"
                    + "El asistente no lo ha contestado: llegar tarde y encima con una respuesta automática"
                    + " queda peor que no contestar.\n\n"
                    + "Entra en WhatsApp y contéstale tú.";
        }

        /**
         * Sin app no hay forma de contestarle: llegó con la ventana de 24 h ya cerrada, y el panel no envía fuera de
         * ella. El asistente no se calla con él: si vuelve a escribir, le contesta.
         */
        @Override
        public String ownerText(AnswerPlace place) {
            return place.whatsappApp() ? ownerText()
                    : "Ha llegado un mensaje con mucho retraso.\n\n"
                            + "El asistente no lo ha contestado, y WhatsApp ya no deja escribirle: han pasado más de 24"
                            + " horas.\n\n"
                            + "No tienes que hacer nada: si vuelve a escribir, el asistente le contesta.";
        }
    }

    /**
     * Un mensaje no se ha podido atender por un fallo (nuestro, de Firestore o de Meta al enviar) y el cliente no ha
     * recibido nada: le toca al negocio. Uno por hora. En salud, sin seudónimo (I10). inPanel: el mensaje ha quedado
     * como consulta en el panel (nunca en salud ni en una nota de voz).
     */
    record MessageUnattended(ContactPseudonym pseudonym, boolean inPanel) implements BusinessNotice {

        public MessageUnattended(ContactPseudonym pseudonym) {
            this(pseudonym, false);
        }

        @Override
        public String kind() {
            return "sin_atender";
        }

        @Override
        public String ownerSubject() {
            return "Un mensaje de WhatsApp se ha quedado sin respuesta";
        }

        @Override
        public String ownerText() {
            return "El asistente no ha podido atender un mensaje por un fallo, y el cliente no ha recibido nada.\n\n"
                    + "Entra en WhatsApp y contéstale tú.\n\n"
                    + "Pablo ya está avisado del fallo.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            if (place.whatsappApp()) {
                return ownerText();
            }
            String panel = panelTodo(place, inPanel, "Está en tu panel y se contesta desde ahí:", "Contéstale");
            return "El asistente no ha podido atender un mensaje por un fallo, y el cliente no ha recibido nada.\n\n"
                    + (panel != null ? panel : "Si vuelve a escribir, el asistente le contesta.")
                    + "\n\nPablo ya está avisado del fallo.";
        }
    }

    /**
     * Han fallado todos los modelos y se ha mandado la respuesta fija. inPanel: el mensaje ha quedado como consulta en
     * el panel.
     */
    record AiUnavailable(ContactPseudonym pseudonym, boolean inPanel) implements BusinessNotice {

        public AiUnavailable(ContactPseudonym pseudonym) {
            this(pseudonym, false);
        }

        @Override
        public String kind() {
            return "ia_caida";
        }

        @Override
        public String ownerSubject() {
            return "Un cliente te espera en WhatsApp";
        }

        @Override
        public String ownerText() {
            return "El asistente no ha podido contestar un mensaje.\n\n"
                    + "Le ha mandado tu respuesta de espera, así que el cliente sabe que le vais a escribir.\n\n"
                    + "Entra en WhatsApp y contéstale tú en cuanto puedas.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            if (place.whatsappApp()) {
                return ownerText();
            }
            String panel = panelTodo(place, inPanel, "Está en tu panel y se contesta desde ahí:", "Contéstale");
            return "El asistente no ha podido contestar un mensaje.\n\n"
                    + "Le ha mandado tu respuesta de espera, así que el cliente sabe que le vais a escribir.\n\n"
                    + (panel != null ? panel
                            : "No se ha podido dejar en tu panel, así que no tienes cómo escribirle: si vuelve a escribir,"
                                    + " el asistente le contesta.");
        }
    }

    /**
     * Un contacto ha pasado el tope de audio del día (docs/voz/03-diseno.md, 3.13). No es el aviso del límite de
     * mensajes: aquí el asistente le sigue contestando a lo que escriba.
     */
    record ContactOverVoiceLimit(ContactPseudonym pseudonym) implements BusinessNotice {

        @Override
        public String kind() {
            return "tope_audio";
        }

        @Override
        public String ownerSubject() {
            return "Alguien ha mandado muchos audios hoy a tu WhatsApp";
        }

        @Override
        public String ownerText() {
            return "Un contacto ha pasado el límite de audios de hoy.\n\n"
                    + "El asistente ya no escucha sus audios hasta mañana, pero le sigue contestando a lo que escriba.\n\n"
                    + "Si quieres, échale un ojo en WhatsApp.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            return place.whatsappApp() ? ownerText()
                    : "Un contacto ha pasado el límite de audios de hoy.\n\n"
                            + "El asistente ya no escucha sus audios hasta mañana, pero le sigue contestando a lo que"
                            + " escriba. No tienes que hacer nada.";
        }
    }

    /** El negocio ha pasado el tope mensual de voz: el asistente ya no escucha audios hasta el día 1; lo escrito, sí. */
    record VoiceBudgetCut() implements BusinessNotice {

        @Override
        public ContactPseudonym pseudonym() {
            return null;
        }

        @Override
        public String kind() {
            return "corte_voz";
        }

        @Override
        public String ownerSubject() {
            return "El asistente ha dejado de escuchar audios este mes";
        }

        @Override
        public String ownerText() {
            return "Este mes se ha gastado el límite de audios de tu asistente.\n\n"
                    + "Desde ahora, a quien mande un audio le pide que lo escriba, hasta el día 1 o hasta que lo"
                    + " ampliemos.\n\n"
                    + "A los mensajes escritos les sigue contestando como siempre. Si quieres ampliarlo, habla con Pablo.";
        }
    }

    /** El negocio ha pasado el tope duro del presupuesto: respuesta fija y sin IA hasta el día 1. */
    record BudgetCut(ContactPseudonym pseudonym) implements BusinessNotice {

        @Override
        public String kind() {
            return "corte_presupuesto";
        }

        @Override
        public String ownerSubject() {
            return "El asistente ha dejado de usar la IA este mes";
        }

        @Override
        public String ownerText() {
            return "Este mes se ha gastado el límite de inteligencia artificial de tu asistente.\n\n"
                    + "Desde ahora contesta a todos con tu respuesta de espera, hasta el día 1"
                    + " o hasta que lo ampliemos.\n\n"
                    + "Los mensajes te siguen llegando a WhatsApp. Contéstalos tú, o habla con Pablo para ampliarlo.";
        }

        /** Sin app no le llegan a ningún sitio: solo queda ampliarlo. */
        @Override
        public String ownerText(AnswerPlace place) {
            return place.whatsappApp() ? ownerText()
                    : "Este mes se ha gastado el límite de inteligencia artificial de tu asistente.\n\n"
                            + "Desde ahora contesta a todos con tu respuesta de espera, hasta el día 1"
                            + " o hasta que lo ampliemos.\n\n"
                            + "Mientras, no tienes otra forma de contestarles: habla con Pablo para ampliarlo.";
        }
    }

    /**
     * El asistente ha pasado un mensaje al negocio (plan C4) y se ha callado con ese contacto: le toca al negocio.
     * reason: por qué (persona, queja, insulto o salud); el correo lo dice sin ningún detalle del mensaje. En un
     * tema de salud el seudónimo va a null: ni el log une a ese contacto con la salud (I10).
     */
    record HandoffRequested(ContactPseudonym pseudonym, HandoffReason reason, Excerpt excerpt) implements BusinessNotice {

        public HandoffRequested {
            if (reason == null) {
                reason = HandoffReason.PERSONA;
            }
            if (reason == HandoffReason.SALUD) {
                pseudonym = null;
                excerpt = null;
            }
        }

        public HandoffRequested(ContactPseudonym pseudonym, HandoffReason reason) {
            this(pseudonym, reason, null);
        }

        public HandoffRequested(ContactPseudonym pseudonym) {
            this(pseudonym, HandoffReason.PERSONA);
        }

        @Override
        public String kind() {
            return switch (reason) {
                case PERSONA -> "persona";
                case QUEJA -> "queja";
                case INSULTO -> "insulto";
                case SALUD -> "salud";
            };
        }

        @Override
        public String ownerSubject() {
            return switch (reason) {
                case PERSONA -> "Un cliente quiere hablar contigo por WhatsApp";
                case QUEJA -> "Un cliente se ha quejado por WhatsApp";
                case INSULTO -> "Un cliente se ha puesto borde por WhatsApp";
                case SALUD -> "Un cliente pregunta algo de salud por WhatsApp";
            };
        }

        @Override
        public String ownerText() {
            return ownerText(AnswerPlace.UNKNOWN);
        }

        /**
         * Lo que ha pasado y, detrás, dónde contestar. En salud no hay panel: de ese mensaje no se guarda nada, así que
         * no hay consulta a la que mandar al negocio (I10). Un negocio sin app no tiene dónde contestarle, así que el
         * asistente no se calla con ese cliente: le ha dicho que lo hable con el negocio en persona o por teléfono
         * (decidido por Pablo el 21/11/2026).
         */
        @Override
        public String ownerText(AnswerPlace place) {
            if (reason == HandoffReason.SALUD && !place.whatsappApp()) {
                return "Un cliente ha escrito algo de salud (una alergia, un tratamiento, una molestia).\n\n"
                        + "El asistente no contesta nada de eso ni lo guarda: le ha dicho que lo hable con vosotros en"
                        + " persona o por teléfono, y le sigue contestando a lo demás.\n\n"
                        + "De ese mensaje no queda nada, tampoco en tu panel. No tienes que hacer nada.";
            }
            String what = switch (reason) {
                case PERSONA -> "Un cliente ha pedido que le conteste una persona.\n\n"
                        + "El asistente le ha dicho que le escribes tú y ha dejado de contestarle.";
                case QUEJA -> "Un cliente ha escrito con una queja.\n\n"
                        + "El asistente no ha entrado en el fondo: le ha dicho que lo mira una persona y que le escribes"
                        + " tú, y ha dejado de contestarle.";
                case INSULTO -> "Un cliente ha escrito con malas formas.\n\n"
                        + "El asistente ha dejado de contestarle y le ha dicho que le escribes tú.";
                case SALUD -> "Un cliente ha escrito algo de salud (una alergia, un tratamiento, una molestia).\n\n"
                        + "El asistente no contesta nada de eso ni lo guarda: le ha dicho que le escribes tú y ha dejado"
                        + " de contestarle.";
            };
            String inWhatsApp = switch (reason) {
                case PERSONA -> "Entra en WhatsApp y escríbele en cuanto puedas.";
                case QUEJA -> "Entra en WhatsApp, lee lo que ha pasado y escríbele en cuanto puedas.";
                case INSULTO -> "Entra en WhatsApp y decide tú cómo seguir.";
                case SALUD -> "Entra en WhatsApp y contéstale tú.";
            };
            String todo;
            if (!place.hasPanel() || reason == HandoffReason.SALUD) {
                todo = inWhatsApp;
            } else if (place.whatsappApp()) {
                todo = inWhatsApp + " También puedes contestarle desde tu panel:\n" + place.panel();
            } else {
                todo = switch (reason) {
                    case PERSONA -> "Contéstale desde tu panel:\n" + place.panel() + "\n\n"
                            + "Hazlo hoy: " + WINDOW + ".";
                    case QUEJA -> "Lo que ha escrito está en tu panel y se contesta desde ahí:\n" + place.panel() + "\n\n"
                            + "Contéstale hoy: " + WINDOW + ".";
                    default -> "Lo que ha escrito está en tu panel:\n" + place.panel() + "\n\n"
                            + "Decide tú cómo seguir. Si le contestas, hazlo hoy: " + WINDOW + ".";
                };
            }
            return withExcerpt(what + "\n\n" + todo, excerpt);
        }
    }

    /**
     * En una hora han llegado más avisos de contactos distintos (persona, queja, consulta, abuso) de los que se mandan
     * uno a uno (sent): este es el último de la hora, para que una avalancha de números no inunde el correo del negocio.
     * Sin contacto: habla de varios.
     */
    record ContactNoticesCapped(int sent) implements BusinessNotice {

        @Override
        public ContactPseudonym pseudonym() {
            return null;
        }

        @Override
        public String kind() {
            return "avisos_tope";
        }

        @Override
        public String ownerSubject() {
            return "Te están escribiendo muchos clientes a la vez";
        }

        @Override
        public String ownerText() {
            return "En la última hora te he avisado de " + sent + " clientes distintos y siguen llegando.\n\n"
                    + "Hasta que pase la hora no te mando un correo por cada uno: lo que te toca contestar está en WhatsApp"
                    + " y las consultas, en el panel.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            if (place.whatsappApp()) {
                return ownerText();
            }
            return "En la última hora te he avisado de " + sent + " clientes distintos y siguen llegando.\n\n"
                    + "Hasta que pase la hora no te mando un correo por cada uno: lo que te toca contestar está en tu"
                    + " panel" + (place.hasPanel() ? ":\n" + place.panel() : ".");
        }
    }

    /**
     * La IA no sabía contestar con la ficha ([NO_SE]) o el validador paró su respuesta: al cliente se le ha dicho que se
     * lo consulta el negocio, el asistente se ha callado con él y le toca al negocio. linkOnly: lo que mandó el cliente
     * era solo un enlace (SharedLink), y el aviso lo dice en vez de hablar de una pregunta; es un sí o un no, nunca el
     * enlace ni el texto.
     */
    record QuestionPending(ContactPseudonym pseudonym, Excerpt excerpt, boolean linkOnly) implements BusinessNotice {

        public QuestionPending(ContactPseudonym pseudonym, Excerpt excerpt) {
            this(pseudonym, excerpt, false);
        }

        public QuestionPending(ContactPseudonym pseudonym) {
            this(pseudonym, null);
        }

        @Override
        public String kind() {
            return "consulta";
        }

        @Override
        public String ownerSubject() {
            return linkOnly ? "Un cliente te ha mandado un enlace por WhatsApp"
                    : "Un cliente ha preguntado algo que el asistente no sabe";
        }

        @Override
        public String ownerText() {
            return ownerText(AnswerPlace.UNKNOWN);
        }

        /**
         * Qué ha pasado, dónde se contesta, hasta cuándo y cómo se guarda la respuesta para la próxima vez. Con un
         * enlace suelto no se ofrece guardarla: no es algo que pregunten a menudo.
         */
        @Override
        public String ownerText(AnswerPlace place) {
            String what = linkOnly
                    ? "Un cliente te ha mandado un enlace, sin escribir nada más. El asistente no abre enlaces: le ha dicho"
                            + " que te lo pasa y que le contesta una persona."
                    : "Un cliente ha preguntado algo que el asistente no sabe. No se lo ha inventado: le ha dicho que te lo"
                            + " pasa y que le contesta una persona.";
            String sent = linkOnly ? "lo que ha mandado" : "su pregunta";
            String todo;
            String learn;
            if (!place.hasPanel()) {
                todo = "El asistente ha dejado de contestarle. Entra en WhatsApp, mira " + sent + " y contéstale en cuanto"
                        + " puedas.";
                learn = "Si es algo que preguntan a menudo, pide que se añada a la ficha y el asistente lo contestará la"
                        + " próxima vez.";
            } else if (place.whatsappApp()) {
                todo = "Entra en tu WhatsApp, mira " + sent + " y contéstale. También puedes hacerlo desde tu panel:\n"
                        + place.panel() + "\n\n"
                        + "Mientras, el asistente no le contesta.";
                learn = "Si es algo que preguntan a menudo, contéstale desde el panel y marca «" + LEARN_LABEL + "»: el"
                        + " asistente ya lo sabrá.";
            } else {
                todo = (linkOnly ? "Lo que ha mandado" : "Su pregunta") + " está en tu panel y se contesta desde ahí:\n"
                        + place.panel() + "\n\n"
                        + "Contéstale hoy: " + WINDOW + ". Mientras, el asistente no le contesta.";
                learn = "Si es algo que preguntan a menudo, marca «" + LEARN_LABEL + "» al contestar y el asistente ya lo"
                        + " sabrá.";
            }
            return withExcerpt(what + "\n\n" + todo + (linkOnly ? "" : "\n\n" + learn), excerpt);
        }
    }

    /**
     * Una cita apuntada, cambiada o cancelada por el asistente en la agenda del negocio: el negocio se entera por
     * correo, sin teléfono ni texto (la conversación la ve en su app). when, service y professional son texto
     * para el correo («martes 27 de octubre, a las 10:30»; «Corte caballero»; «Marc» o vacío).
     */
    record AppointmentChanged(ContactPseudonym pseudonym, Change change, String when, String service,
            String professional) implements BusinessNotice {

        public enum Change { NUEVA, CAMBIADA, CANCELADA }

        @Override
        public String kind() {
            return "cita";
        }

        @Override
        public String ownerSubject() {
            return switch (change) {
                case NUEVA -> "Cita nueva por WhatsApp: " + when;
                case CAMBIADA -> "Cita cambiada por WhatsApp: " + when;
                case CANCELADA -> "Cita cancelada por WhatsApp: " + when;
            };
        }

        @Override
        public String ownerText() {
            String who = professional == null || professional.isBlank() ? "" : "\nCon " + professional;
            String what = switch (change) {
                case NUEVA -> "Un cliente ha reservado por WhatsApp:";
                case CAMBIADA -> "Un cliente ha cambiado su cita por WhatsApp. Queda así:";
                case CANCELADA -> "Un cliente ha cancelado su cita por WhatsApp:";
            };
            return what + "\n\n" + service + "\n" + when + who + "\n\nLa conversación la tienes en tu WhatsApp."
                    + (change == Change.CANCELADA ? " El hueco queda libre." : " No tienes que hacer nada.");
        }

        @Override
        public String ownerText(AnswerPlace place) {
            if (place.whatsappApp()) {
                return ownerText();
            }
            String who = professional == null || professional.isBlank() ? "" : "\nCon " + professional;
            String what = switch (change) {
                case NUEVA -> "Un cliente ha reservado por WhatsApp:";
                case CAMBIADA -> "Un cliente ha cambiado su cita por WhatsApp. Queda así:";
                case CANCELADA -> "Un cliente ha cancelado su cita por WhatsApp:";
            };
            return what + "\n\n" + service + "\n" + when + who + "\n\n"
                    + (change == Change.CANCELADA ? "El hueco queda libre." : "No tienes que hacer nada.");
        }
    }

    /** La agenda no ha respondido: el cliente ha recibido el aviso de que lo intente más tarde. */
    record AgendaUnavailable(ContactPseudonym pseudonym) implements BusinessNotice {

        @Override
        public String kind() {
            return "agenda_caida";
        }

        @Override
        public String ownerSubject() {
            return "El asistente no ha podido mirar tu agenda";
        }

        @Override
        public String ownerText() {
            return "Un cliente ha pedido cita por WhatsApp y el asistente no ha podido mirar la agenda.\n\n"
                    + "Le ha dicho que lo intente en unos minutos. Si se repite, Pablo ya está avisado.\n\n"
                    + "Entra en WhatsApp por si quieres contestarle tú.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            return place.whatsappApp() ? ownerText()
                    : "Un cliente ha pedido cita por WhatsApp y el asistente no ha podido mirar la agenda.\n\n"
                            + "Le ha dicho que lo intente en unos minutos. Si se repite, Pablo ya está avisado.\n\n"
                            + "No tienes que hacer nada: si vuelve a probar y la agenda ya responde, el asistente le da"
                            + " la cita.";
        }
    }

    /**
     * Una cita se escribió en la agenda pero al releerla no cuadraba: el cliente no recibió el «Hecho». inPanel: el
     * cliente ha quedado como consulta en el panel, para escribirle desde ahí.
     */
    record BookingUnverified(ContactPseudonym pseudonym, boolean inPanel) implements BusinessNotice {

        public BookingUnverified(ContactPseudonym pseudonym) {
            this(pseudonym, false);
        }

        @Override
        public String kind() {
            return "cita_sin_verificar";
        }

        @Override
        public String ownerSubject() {
            return "Revisa una cita de WhatsApp";
        }

        @Override
        public String ownerText() {
            return "Un cliente ha reservado, cambiado o cancelado una cita por WhatsApp, pero el asistente no ha podido"
                    + " comprobar que haya quedado bien en la agenda.\n\n"
                    + "Al cliente le ha dicho que se lo confirmáis vosotros. Mira la agenda y escríbele por WhatsApp.";
        }

        @Override
        public String ownerText(AnswerPlace place) {
            if (place.whatsappApp()) {
                return ownerText();
            }
            String panel = panelTodo(place, inPanel, "Le puedes escribir desde tu panel:", "Hazlo");
            return "Un cliente ha reservado, cambiado o cancelado una cita por WhatsApp, pero el asistente no ha podido"
                    + " comprobar que haya quedado bien en la agenda.\n\n"
                    + "Al cliente le ha dicho que se lo confirmáis vosotros. Mira la agenda.\n\n"
                    + (panel != null ? panel
                            : "No se ha podido dejar en tu panel, así que no tienes cómo escribirle.");
        }
    }

    /**
     * El número del negocio se ha desconectado de la plataforma (account_update de Meta, coexistencia) y el asistente
     * ya no contesta. initiator: quién lo hizo según Meta (USER, el propio negocio; SYSTEM, WhatsApp), o null si no lo
     * dijo; reason: el motivo, o null. No es de ningún contacto: el seudónimo va a null.
     */
    record AssistantDisconnected(Initiator initiator, DisconnectReason reason) implements BusinessNotice {

        @Override
        public ContactPseudonym pseudonym() {
            return null;
        }

        @Override
        public String kind() {
            return "asistente_desconectado";
        }

        @Override
        public String ownerSubject() {
            return "Tu WhatsApp se ha desconectado del asistente";
        }

        @Override
        public String ownerText() {
            if (initiator == Initiator.USER) {
                return "Has desconectado tu WhatsApp de la plataforma desde tu app, así que el asistente ya no contesta"
                        + " en tu número.\n\n"
                        + "Si no querías, vuelve a conectarlo en Ajustes > Cuenta > Plataforma para empresas, o escribe a"
                        + " Pablo.";
            }
            String why = reason == null ? "" : " (" + reason.inWords() + ")";
            return "WhatsApp ha desconectado tu número de la plataforma" + why + ", así que el asistente ya no"
                    + " contesta.\n\n"
                    + "Pablo ya está avisado y te escribe.";
        }
    }
}
