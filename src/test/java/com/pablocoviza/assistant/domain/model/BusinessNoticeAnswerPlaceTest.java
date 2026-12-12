package com.pablocoviza.assistant.domain.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Los avisos que dejan una consulta en el panel mandan al negocio a donde puede contestar (20/11/2026: el aviso mandó
 * a WhatsApp a Barbería Norte, que no tiene app, y nombraba a Pablo en un correo que era el de Pablo): al panel, con su
 * dirección y sin enlace mágico; a WhatsApp, solo si el negocio tiene app.
 */
class BusinessNoticeAnswerPlaceTest {

    private static final ContactPseudonym CONTACT = new ContactPseudonym("seudonimoContacto01");
    private static final Excerpt EXCERPT = Excerpt.of("Oye, ¿hacéis tinte de barba?").orElseThrow();
    private static final String NOTE = "Transcripción automática de una nota de voz. Puede tener errores.";
    private static final AnswerPlace PANEL_ONLY = new AnswerPlace(false, "pablocoviza.com/panel");
    private static final AnswerPlace APP_AND_PANEL = new AnswerPlace(true, "pablocoviza.com/panel");
    private static final AnswerPlace APP_NO_PANEL = new AnswerPlace(true, null);
    private static final List<AnswerPlace> PLACES = List.of(PANEL_ONLY, APP_AND_PANEL, APP_NO_PANEL, AnswerPlace.UNKNOWN);

    // ------------------------------------------------------------------------------------------ consulta pendiente

    @Test
    void laConsultaDeUnNegocioSinAppMandaAlPanelYNoAWhatsApp() {
        assertThat(new BusinessNotice.QuestionPending(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente ha preguntado algo que el asistente no sabe. No se lo ha inventado: le ha dicho que te lo pasa y \
                que le contesta una persona.

                Su pregunta está en tu panel y se contesta desde ahí:
                pablocoviza.com/panel

                Contéstale hoy: pasadas 24 horas, WhatsApp ya no deja escribirle. Mientras, el asistente no le contesta.

                Si es algo que preguntan a menudo, marca «Guardarla para la próxima vez» al contestar y el asistente ya lo \
                sabrá.""")
                .doesNotContain("Entra en");
    }

    @Test
    void laConsultaDeUnNegocioConAppMandaAWhatsAppYTambienAlPanel() {
        assertThat(new BusinessNotice.QuestionPending(CONTACT).ownerText(APP_AND_PANEL)).isEqualTo("""
                Un cliente ha preguntado algo que el asistente no sabe. No se lo ha inventado: le ha dicho que te lo pasa y \
                que le contesta una persona.

                Entra en tu WhatsApp, mira su pregunta y contéstale. También puedes hacerlo desde tu panel:
                pablocoviza.com/panel

                Mientras, el asistente no le contesta.

                Si es algo que preguntan a menudo, contéstale desde el panel y marca «Guardarla para la próxima vez»: el \
                asistente ya lo sabrá.""");
    }

    /** Sin dirección del panel (staging, o el panel apagado) no hay otro sitio al que mandarle: WhatsApp, como antes. */
    @Test
    void sinPanelLaConsultaMandaAWhatsAppTengaAppONo() {
        String expected = """
                Un cliente ha preguntado algo que el asistente no sabe. No se lo ha inventado: le ha dicho que te lo pasa y \
                que le contesta una persona.

                El asistente ha dejado de contestarle. Entra en WhatsApp, mira su pregunta y contéstale en cuanto puedas.

                Si es algo que preguntan a menudo, pide que se añada a la ficha y el asistente lo contestará la próxima vez.""";

        BusinessNotice notice = new BusinessNotice.QuestionPending(CONTACT);
        assertThat(notice.ownerText(APP_NO_PANEL)).isEqualTo(expected);
        assertThat(notice.ownerText(AnswerPlace.UNKNOWN)).isEqualTo(expected);
        assertThat(notice.ownerText()).isEqualTo(expected);
        assertThat(new AnswerPlace(false, "  ").hasPanel()).as("una dirección en blanco no es un panel").isFalse();
    }

    /** El resumen sigue siendo solo el de una nota de voz, al final y con su nota, mande a donde mande el aviso. */
    @Test
    void conResumenDeUnaNotaDeVozVaDetrasEnCualquierSitio() {
        for (AnswerPlace place : PLACES) {
            String without = new BusinessNotice.QuestionPending(CONTACT).ownerText(place);

            assertThat(new BusinessNotice.QuestionPending(CONTACT, EXCERPT).ownerText(place)).as(place.toString())
                    .isEqualTo(without + "\n\nLo que dijo en su nota de voz:\n«Oye, ¿hacéis tinte de barba?»\n\n" + NOTE);
            assertThat(without).as("sin resumen, ni rastro").doesNotContain("nota de voz", "«Oye");
        }
    }

    /** Un enlace suelto: el aviso lo dice, sin el enlace, y no ofrece guardar la respuesta. */
    @Test
    void unEnlaceSueltoSeDiceEnElAsuntoYEnElCuerpoSinElEnlace() {
        BusinessNotice notice = new BusinessNotice.QuestionPending(CONTACT, null, true);

        assertThat(notice.kind()).as("para logs y métricas sigue siendo una consulta").isEqualTo("consulta");
        assertThat(notice.ownerSubject()).isEqualTo("Un cliente te ha mandado un enlace por WhatsApp");
        assertThat(notice.ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente te ha mandado un enlace, sin escribir nada más. El asistente no abre enlaces: le ha dicho que te \
                lo pasa y que le contesta una persona.

                Lo que ha mandado está en tu panel y se contesta desde ahí:
                pablocoviza.com/panel

                Contéstale hoy: pasadas 24 horas, WhatsApp ya no deja escribirle. Mientras, el asistente no le contesta.""");
        assertThat(notice.ownerText(APP_AND_PANEL))
                .contains("Entra en tu WhatsApp, mira lo que ha mandado y contéstale. También puedes hacerlo desde tu panel:\n"
                        + "pablocoviza.com/panel");
        assertThat(notice.ownerText()).contains("Entra en WhatsApp, mira lo que ha mandado y contéstale en cuanto puedas.");
        for (AnswerPlace place : PLACES) {
            assertThat(notice.ownerText(place)).as(place.toString())
                    .doesNotContain("pregunta", "a menudo", "http", "www.");
        }
        assertThat(new BusinessNotice.QuestionPending(CONTACT).ownerSubject())
                .isEqualTo("Un cliente ha preguntado algo que el asistente no sabe");
    }

    // ------------------------------------------------------------------------------------------ traspaso

    @Test
    void elTraspasoDeUnNegocioSinAppMandaAlPanel() {
        assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA).ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente ha pedido que le conteste una persona.

                El asistente le ha dicho que le escribes tú y ha dejado de contestarle.

                Contéstale desde tu panel:
                pablocoviza.com/panel

                Hazlo hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.""");
        assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.QUEJA).ownerText(PANEL_ONLY)).endsWith("""
                y ha dejado de contestarle.

                Lo que ha escrito está en tu panel y se contesta desde ahí:
                pablocoviza.com/panel

                Contéstale hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.""");
        assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.INSULTO).ownerText(PANEL_ONLY)).endsWith("""
                y le ha dicho que le escribes tú.

                Lo que ha escrito está en tu panel:
                pablocoviza.com/panel

                Decide tú cómo seguir. Si le contestas, hazlo hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.""");
        for (HandoffReason reason : new HandoffReason[] {HandoffReason.PERSONA, HandoffReason.QUEJA, HandoffReason.INSULTO}) {
            assertThat(new BusinessNotice.HandoffRequested(CONTACT, reason).ownerText(PANEL_ONLY)).as(reason.name())
                    .doesNotContain("Entra en");
        }
    }

    @Test
    void elTraspasoDeUnNegocioConAppMandaAWhatsAppYTambienAlPanel() {
        for (HandoffReason reason : new HandoffReason[] {HandoffReason.PERSONA, HandoffReason.QUEJA, HandoffReason.INSULTO}) {
            BusinessNotice notice = new BusinessNotice.HandoffRequested(CONTACT, reason);

            assertThat(notice.ownerText(APP_AND_PANEL)).as(reason.name())
                    .isEqualTo(notice.ownerText() + " También puedes contestarle desde tu panel:\npablocoviza.com/panel");
            assertThat(notice.ownerText(APP_NO_PANEL)).as(reason.name()).isEqualTo(notice.ownerText());
        }
        assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA).ownerText())
                .endsWith("Entra en WhatsApp y escríbele en cuanto puedas.");
    }

    /** El resumen de la nota de voz va detrás de todo, también de la dirección del panel. */
    @Test
    void elTraspasoConResumenLoLlevaDetrasDeLaDireccionDelPanel() {
        for (AnswerPlace place : PLACES) {
            assertThat(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA, EXCERPT).ownerText(place))
                    .as(place.toString())
                    .isEqualTo(new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA).ownerText(place)
                            + "\n\nLo que dijo en su nota de voz:\n«Oye, ¿hacéis tinte de barba?»\n\n" + NOTE);
        }
    }

    /**
     * De un tema de salud no se guarda nada: no hay consulta en el panel, y el aviso no manda a él (I10). Con app,
     * a WhatsApp, como siempre; sin app no hay dónde contestar, y el asistente no se ha callado (21/11/2026).
     */
    @Test
    void enSaludElAvisoNoMandaAlPanel() {
        BusinessNotice notice = new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.SALUD);

        for (AnswerPlace place : List.of(APP_AND_PANEL, APP_NO_PANEL)) {
            assertThat(notice.ownerText(place)).as(place.toString()).isEqualTo("""
                    Un cliente ha escrito algo de salud (una alergia, un tratamiento, una molestia).

                    El asistente no contesta nada de eso ni lo guarda: le ha dicho que le escribes tú y ha dejado de \
                    contestarle.

                    Entra en WhatsApp y contéstale tú.""");
        }
        for (AnswerPlace place : List.of(PANEL_ONLY, AnswerPlace.UNKNOWN)) {
            assertThat(notice.ownerText(place)).as(place.toString()).isEqualTo("""
                    Un cliente ha escrito algo de salud (una alergia, un tratamiento, una molestia).

                    El asistente no contesta nada de eso ni lo guarda: le ha dicho que lo hable con vosotros en persona \
                    o por teléfono, y le sigue contestando a lo demás.

                    De ese mensaje no queda nada, tampoco en tu panel. No tienes que hacer nada.""");
        }
    }

    // ------------------------------------------------------------------------------------------ lo que vale para todos

    /**
     * El correo del negocio puede ser el de Pablo (la demo pública): estos avisos no le dicen a nadie que hable con
     * Pablo. Y ninguno lleva «¡», un enlace mágico ni el esquema de la dirección.
     */
    @Test
    void ningunoNombraAPabloNiLlevaExclamacionDeAperturaNiEnlaceMagico() {
        for (AnswerPlace place : PLACES) {
            for (BusinessNotice notice : List.of(new BusinessNotice.QuestionPending(CONTACT),
                    new BusinessNotice.QuestionPending(CONTACT, EXCERPT), new BusinessNotice.QuestionPending(CONTACT, null, true),
                    new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.PERSONA),
                    new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.QUEJA),
                    new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.INSULTO),
                    new BusinessNotice.HandoffRequested(CONTACT, HandoffReason.SALUD))) {
                assertThat(notice.ownerSubject() + "\n" + notice.ownerText(place)).as(notice.kind() + " " + place)
                        .doesNotContain("Pablo", "¡", "#", "https://", "dueñ");
            }
        }
    }

    // --------------------------------------------------------- los demás avisos, con app y sin app (21/11/2026)

    /** Con app, todos los avisos dicen lo de siempre (ownerText()), haya panel o no. */
    @Test
    void conAppLosDemasAvisosNoCambian() {
        for (AnswerPlace place : List.of(APP_AND_PANEL, APP_NO_PANEL)) {
            for (BusinessNotice notice : others()) {
                assertThat(notice.ownerText(place)).as(notice.kind() + " " + place).isEqualTo(notice.ownerText());
            }
        }
    }

    /** Sin app, ninguno manda a WhatsApp: el negocio no lo tiene. Ni nombra a Pablo para algo que puede hacer solo. */
    @Test
    void sinAppNingunAvisoMandaAWhatsApp() {
        for (AnswerPlace place : List.of(PANEL_ONLY, AnswerPlace.UNKNOWN)) {
            for (BusinessNotice notice : others()) {
                assertThat(notice.ownerText(place)).as(notice.kind() + " " + place)
                        .doesNotContain("Entra en WhatsApp", "en WhatsApp.", "tu WhatsApp", "escríbele por WhatsApp", "¡",
                                "dueñ", "https://");
            }
        }
    }

    @Test
    void elRetrasoSinAppDiceQueNoSePuedeContestar() {
        assertThat(new BusinessNotice.DelayedMessage(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Ha llegado un mensaje con mucho retraso.

                El asistente no lo ha contestado, y WhatsApp ya no deja escribirle: han pasado más de 24 horas.

                No tienes que hacer nada: si vuelve a escribir, el asistente le contesta.""");
    }

    @Test
    void elFalloSinAppMandaAlPanelSiHaQuedadoAhi() {
        assertThat(new BusinessNotice.MessageUnattended(CONTACT, true).ownerText(PANEL_ONLY)).isEqualTo("""
                El asistente no ha podido atender un mensaje por un fallo, y el cliente no ha recibido nada.

                Está en tu panel y se contesta desde ahí:
                pablocoviza.com/panel

                Contéstale hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.

                Pablo ya está avisado del fallo.""");
        String notInPanel = """
                El asistente no ha podido atender un mensaje por un fallo, y el cliente no ha recibido nada.

                Si vuelve a escribir, el asistente le contesta.

                Pablo ya está avisado del fallo.""";
        assertThat(new BusinessNotice.MessageUnattended(CONTACT, false).ownerText(PANEL_ONLY)).isEqualTo(notInPanel);
        assertThat(new BusinessNotice.MessageUnattended(CONTACT, true).ownerText(AnswerPlace.UNKNOWN))
                .as("sin dirección del panel no se le manda ahí").isEqualTo(notInPanel);
    }

    @Test
    void laIaCaidaSinAppMandaAlPanelSiHaQuedadoAhi() {
        assertThat(new BusinessNotice.AiUnavailable(CONTACT, true).ownerText(PANEL_ONLY)).isEqualTo("""
                El asistente no ha podido contestar un mensaje.

                Le ha mandado tu respuesta de espera, así que el cliente sabe que le vais a escribir.

                Está en tu panel y se contesta desde ahí:
                pablocoviza.com/panel

                Contéstale hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.""");
        assertThat(new BusinessNotice.AiUnavailable(CONTACT, false).ownerText(PANEL_ONLY)).isEqualTo("""
                El asistente no ha podido contestar un mensaje.

                Le ha mandado tu respuesta de espera, así que el cliente sabe que le vais a escribir.

                No se ha podido dejar en tu panel, así que no tienes cómo escribirle: si vuelve a escribir, el asistente \
                le contesta.""");
    }

    @Test
    void laCitaSinComprobarSinAppMandaAlPanelSiHaQuedadoAhi() {
        assertThat(new BusinessNotice.BookingUnverified(CONTACT, true).ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente ha reservado, cambiado o cancelado una cita por WhatsApp, pero el asistente no ha podido \
                comprobar que haya quedado bien en la agenda.

                Al cliente le ha dicho que se lo confirmáis vosotros. Mira la agenda.

                Le puedes escribir desde tu panel:
                pablocoviza.com/panel

                Hazlo hoy: pasadas 24 horas, WhatsApp ya no deja escribirle.""");
        assertThat(new BusinessNotice.BookingUnverified(CONTACT, false).ownerText(PANEL_ONLY))
                .endsWith("Mira la agenda.\n\nNo se ha podido dejar en tu panel, así que no tienes cómo escribirle.");
    }

    @Test
    void losAvisosSinNadaQueHacerLoDicen() {
        assertThat(new BusinessNotice.ContactOverDailyLimit(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Un contacto ha pasado el límite de mensajes de hoy.

                Puede ser un bot. O alguien con mucho tiempo libre.

                El asistente ha dejado de contestarle hasta mañana. No tienes que hacer nada.""");
        assertThat(new BusinessNotice.ContactOverVoiceLimit(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Un contacto ha pasado el límite de audios de hoy.

                El asistente ya no escucha sus audios hasta mañana, pero le sigue contestando a lo que escriba. No \
                tienes que hacer nada.""");
        assertThat(new BusinessNotice.AgendaUnavailable(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente ha pedido cita por WhatsApp y el asistente no ha podido mirar la agenda.

                Le ha dicho que lo intente en unos minutos. Si se repite, Pablo ya está avisado.

                No tienes que hacer nada: si vuelve a probar y la agenda ya responde, el asistente le da la cita.""");
        assertThat(new BusinessNotice.AppointmentChanged(CONTACT, BusinessNotice.AppointmentChanged.Change.NUEVA,
                "martes 27 de octubre, a las 10:30", "Corte caballero", "Marc").ownerText(PANEL_ONLY)).isEqualTo("""
                Un cliente ha reservado por WhatsApp:

                Corte caballero
                martes 27 de octubre, a las 10:30
                Con Marc

                No tienes que hacer nada.""");
        assertThat(new BusinessNotice.AppointmentChanged(CONTACT, BusinessNotice.AppointmentChanged.Change.CANCELADA,
                "martes 27 de octubre, a las 10:30", "Corte caballero", "").ownerText(PANEL_ONLY))
                .endsWith("a las 10:30\n\nEl hueco queda libre.");
    }

    /** Sin app, los mensajes no le llegan a ningún sitio: decirle que le siguen llegando a WhatsApp era falso. */
    @Test
    void elPresupuestoAgotadoSinAppNoDiceQueLeLleganAWhatsApp() {
        assertThat(new BusinessNotice.BudgetCut(CONTACT).ownerText(PANEL_ONLY)).isEqualTo("""
                Este mes se ha gastado el límite de inteligencia artificial de tu asistente.

                Desde ahora contesta a todos con tu respuesta de espera, hasta el día 1 o hasta que lo ampliemos.

                Mientras, no tienes otra forma de contestarles: habla con Pablo para ampliarlo.""");
    }

    @Test
    void muchosAvisosALaVezSinAppMandanAlPanel() {
        assertThat(new BusinessNotice.ContactNoticesCapped(5).ownerText(PANEL_ONLY)).isEqualTo("""
                En la última hora te he avisado de 5 clientes distintos y siguen llegando.

                Hasta que pase la hora no te mando un correo por cada uno: lo que te toca contestar está en tu panel:
                pablocoviza.com/panel""");
    }

    /** El tope de voz del mes y la desconexión (solo con coexistencia, o sea con app) no cambian. */
    @Test
    void elTopeDeVozYLaDesconexionNoCambian() {
        for (BusinessNotice notice : List.of(new BusinessNotice.VoiceBudgetCut(),
                new BusinessNotice.AssistantDisconnected(null, null))) {
            for (AnswerPlace place : PLACES) {
                assertThat(notice.ownerText(place)).as(notice.kind() + " " + place).isEqualTo(notice.ownerText());
            }
        }
    }

    private static List<BusinessNotice> others() {
        return List.of(new BusinessNotice.ContactOverDailyLimit(CONTACT), new BusinessNotice.DelayedMessage(CONTACT),
                new BusinessNotice.MessageUnattended(CONTACT, true), new BusinessNotice.MessageUnattended(CONTACT, false),
                new BusinessNotice.AiUnavailable(CONTACT, true), new BusinessNotice.AiUnavailable(CONTACT, false),
                new BusinessNotice.ContactOverVoiceLimit(CONTACT), new BusinessNotice.BudgetCut(CONTACT),
                new BusinessNotice.ContactNoticesCapped(5), new BusinessNotice.AgendaUnavailable(CONTACT),
                new BusinessNotice.BookingUnverified(CONTACT, true), new BusinessNotice.BookingUnverified(CONTACT, false),
                new BusinessNotice.AppointmentChanged(CONTACT, BusinessNotice.AppointmentChanged.Change.CAMBIADA,
                        "martes 27 de octubre, a las 10:30", "Corte caballero", "Marc"));
    }

    /** La casilla que nombra el aviso es la que el negocio ve en el panel, letra por letra. */
    @Test
    void laCasillaQueNombraElAvisoEsLaDelPanel() throws IOException {
        String page = new ClassPathResource("panel/panel.html").getContentAsString(StandardCharsets.UTF_8);

        assertThat(page).contains("'" + BusinessNotice.LEARN_LABEL + "'");
    }
}
