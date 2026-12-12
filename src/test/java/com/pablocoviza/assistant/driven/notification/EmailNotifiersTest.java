package com.pablocoviza.assistant.driven.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.DisconnectReason;
import com.pablocoviza.assistant.domain.model.Initiator;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailed;
import com.pablocoviza.assistant.driven.email.ScalewayEmailClient;
import com.pablocoviza.assistant.support.FakeTelemetry;
import com.pablocoviza.assistant.support.StubHttpServer;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.RestClient;

class EmailNotifiersTest {

    private static final Business WITH_OWNER = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback", "negocio@example.com");
    /** Un negocio con su número en la app WhatsApp Business (coexistencia). */
    private static final Business WITH_APP = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback", "negocio@example.com", null, null, null, null, null, null, true);
    private static final Business WITHOUT_OWNER = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890",
            "instrucciones", "fallback");
    private static final BusinessNotice NOTICE = new BusinessNotice.AiUnavailable(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"));

    private final StubHttpServer server = new StubHttpServer();
    private final ScalewayEmailClient client = new ScalewayEmailClient(
            RestClient.builder().baseUrl(server.baseUrl()).build(), "clave", "proyecto", "avisos@avisos.example.com");
    private final List<String> logged = new ArrayList<>();
    private final FakeTelemetry telemetry = new FakeTelemetry();

    @AfterEach
    void tearDown() {
        server.close();
    }

    @Test
    void mandaElAvisoAlNegocioSinTelefonoYLoDejaEnElLog() {
        new EmailBusinessNotifier((b, n) -> logged.add(n.kind()), client, Runnable::run, telemetry).notify(WITH_OWNER, NOTICE);

        assertThat(logged).containsExactly("ia_caida");
        assertThat(server.requests()).isEqualTo(1);
        assertThat(server.lastBody())
                .contains("\"to\":[{\"email\":\"negocio@example.com\"}]")
                .contains("\"name\":\"Asistente de Estudio Nora\"")
                .contains(NOTICE.ownerSubject())
                .contains("No hace falta contestar")
                .doesNotContainPattern("\\d{9,}");
        assertThat(telemetry.of(NoticeEmailed.class))
                .containsExactly(new NoticeEmailed(WITH_OWNER.id(), "ia_caida", NoticeEmailResult.ENVIADO));
    }

    /** El correo de la desconexión del número: no es de ningún contacto, así que ni seudónimo ni teléfono. */
    @Test
    void elAvisoDeQueElAsistenteSeHaDesconectadoSaleConSuAsuntoSinSeudonimoNiTelefono() {
        BusinessNotice byBusiness = new BusinessNotice.AssistantDisconnected(Initiator.USER, DisconnectReason.ACCOUNT_DISCONNECTED);
        BusinessNotice bySystem = new BusinessNotice.AssistantDisconnected(Initiator.SYSTEM, DisconnectReason.PRIMARY_INACTIVITY);
        EmailBusinessNotifier notifier = new EmailBusinessNotifier((b, n) -> logged.add(n.kind() + ":" + n.pseudonym()), client,
                Runnable::run, telemetry);

        notifier.notify(WITH_OWNER, byBusiness);
        assertThat(server.lastBody())
                .contains("\"to\":[{\"email\":\"negocio@example.com\"}]")
                .contains("\"subject\":\"Tu WhatsApp se ha desconectado del asistente\"")
                .contains("Has desconectado tu WhatsApp de la plataforma desde tu app, así que el asistente ya no contesta"
                        + " en tu número.")
                .contains("Plataforma para empresas", "escribe a Pablo")
                .doesNotContainPattern("\\d{9,}");
        notifier.notify(WITH_OWNER, bySystem);
        assertThat(server.lastBody())
                .contains("WhatsApp ha desconectado tu número de la plataforma (la app de WhatsApp Business lleva demasiado"
                        + " tiempo sin abrirse en el móvil), así que el asistente ya no contesta.")
                .contains("Pablo ya está avisado y te escribe.");

        assertThat(logged).containsExactly("asistente_desconectado:null", "asistente_desconectado:null");
        assertThat(byBusiness.pseudonym()).isNull();
        assertThat(new BusinessNotice.AssistantDisconnected(null, null).ownerText())
                .isEqualTo("WhatsApp ha desconectado tu número de la plataforma, así que el asistente ya no contesta.\n\n"
                        + "Pablo ya está avisado y te escribe.");
    }

    /**
     * El extracto de una nota de voz va en el cuerpo del correo, escapado, y nunca en el asunto (Scaleway lo guarda) ni
     * en el log (docs/voz/03-diseno.md, 3.12).
     */
    @Test
    void elExtractoDeUnaNotaDeVozVaEnElCuerpoYNoEnElAsuntoNiEnElLog() {
        BusinessNotice notice = new BusinessNotice.HandoffRequested(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"),
                com.pablocoviza.assistant.domain.model.HandoffReason.PERSONA,
                com.pablocoviza.assistant.domain.model.Excerpt.of("Quiero hablar con <b>alguien</b> de la tienda").orElseThrow());

        new EmailBusinessNotifier((b, n) -> logged.add(n.kind() + ":" + n), client, Runnable::run, telemetry)
                .notify(WITH_OWNER, notice);

        assertThat(server.lastBody())
                .contains("\"subject\":\"Un cliente quiere hablar contigo por WhatsApp\"")
                .contains("Quiero hablar con <b>alguien</b> de la tienda")
                .as("en el HTML, escapado").contains("&lt;b&gt;alguien&lt;/b&gt;")
                .contains("Transcripción automática de una nota de voz. Puede tener errores.");
        assertThat(logged).singleElement().asString().startsWith("persona:").doesNotContain("tienda", "alguien");
    }

    /**
     * La consulta pendiente manda al negocio a donde puede contestar (20/11/2026): sin app, al panel, con su dirección
     * sin enlace mágico; con app, a WhatsApp y al panel. La dirección va también en el HTML, como texto.
     */
    @Test
    void laConsultaPendienteMandaAlPanelYAWhatsAppSoloSiElNegocioTieneApp() {
        BusinessNotice notice = new BusinessNotice.QuestionPending(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe"));
        EmailBusinessNotifier notifier = new EmailBusinessNotifier((b, n) -> logged.add(n.kind()), client, Runnable::run,
                telemetry, "pablocoviza.example/panel");

        notifier.notify(WITH_OWNER, notice);
        assertThat(server.lastBody()).as("sin app: solo el panel")
                .contains("\"subject\":\"Un cliente ha preguntado algo que el asistente no sabe\"")
                .contains("Su pregunta está en tu panel y se contesta desde ahí:\\npablocoviza.example/panel")
                .as("en el HTML, la dirección en su línea y sin etiqueta de enlace")
                .contains("se contesta desde ah&iacute;:<br>pablocoviza.example/panel</p>")
                .contains("Guardarla para la próxima vez")
                .doesNotContain("Entra en", "Pablo", "¡", "/panel#", "<a ");

        notifier.notify(WITH_APP, notice);
        assertThat(server.lastBody()).as("con app: WhatsApp y también el panel")
                .contains("Entra en tu WhatsApp, mira su pregunta y contéstale. También puedes hacerlo desde tu panel:"
                        + "\\npablocoviza.example/panel")
                .doesNotContain("Pablo", "¡", "/panel#");
        assertThat(logged).containsExactly("consulta", "consulta");
    }

    /** Sin dirección del panel en este entorno, el aviso no nombra el panel: manda a WhatsApp, como antes. */
    @Test
    void sinDireccionDelPanelLaConsultaMandaAWhatsApp() {
        new EmailBusinessNotifier((b, n) -> logged.add(n.kind()), client, Runnable::run, telemetry)
                .notify(WITH_OWNER, new BusinessNotice.QuestionPending(new ContactPseudonym("Q2f9xT_k3LmZ0aB7c-RwYe")));

        assertThat(server.lastBody()).contains("Entra en WhatsApp, mira su pregunta y contéstale en cuanto puedas.")
                .doesNotContain("panel", "Pablo");
    }

    @Test
    void sinCorreoDelNegocioSoloQuedaEnElLog() {
        new EmailBusinessNotifier((b, n) -> logged.add(n.kind()), client, Runnable::run, telemetry).notify(WITHOUT_OWNER, NOTICE);

        assertThat(logged).containsExactly("ia_caida");
        assertThat(server.requests()).isZero();
        assertThat(telemetry.of(NoticeEmailed.class)).as("sin correo no hay intento que contar").isEmpty();
    }

    @Test
    void siScalewayFallaElAvisoNoRompeLaAtencion() {
        server.respond(500, "{}");

        assertThatCode(() -> new EmailBusinessNotifier((b, n) -> logged.add(n.kind()), client, Runnable::run, telemetry)
                .notify(WITH_OWNER, NOTICE)).doesNotThrowAnyException();
        assertThat(logged).containsExactly("ia_caida");
        // El fallo queda en un evento, para la alerta «Avisos al negocio sin entregar», y no solo en el log.
        assertThat(telemetry.of(NoticeEmailed.class))
                .containsExactly(new NoticeEmailed(WITH_OWNER.id(), "ia_caida", NoticeEmailResult.ERROR));
    }

    @Test
    void elAvisoDePresupuestoVaAlOperadorConElTextoEscapadoEnHtml() {
        new EmailOperatorNotifier(n -> logged.add(n.text()), client, "pablo@example.com", Runnable::run)
                .notify(OperatorNotice.budget(WITHOUT_OWNER, "Lleva 24 € de 30 € <este mes>"));

        assertThat(logged).containsExactly("Lleva 24 € de 30 € <este mes>");
        assertThat(server.lastBody())
                .contains("\"to\":[{\"email\":\"pablo@example.com\"}]")
                .contains("\"subject\":\"Presupuesto de Estudio Nora\"")
                .contains("&lt;este mes&gt;");
    }

    @Test
    void cadaAvisoDelOperadorSaleConSuPropioAsuntoConNegocioOSinEl() {
        EmailOperatorNotifier notifier =
                new EmailOperatorNotifier(n -> logged.add(n.kind()), client, "pablo@example.com", Runnable::run);

        notifier.notify(OperatorNotice.agendaDown(WITH_OWNER, "La agenda no responde"));
        assertThat(server.lastBody()).contains("\"subject\":\"La agenda de Estudio Nora no responde\"");
        notifier.notify(OperatorNotice.numberDisconnected(WITH_OWNER, "Meta lo ha desconectado"));
        assertThat(server.lastBody()).contains("\"subject\":\"El WhatsApp de Estudio Nora se ha desconectado\"");
        notifier.notify(OperatorNotice.numberReconnected(WITH_OWNER, "Ha vuelto"));
        assertThat(server.lastBody()).contains("\"subject\":\"El WhatsApp de Estudio Nora se ha vuelto a conectar\"");
        notifier.notify(OperatorNotice.accountUnmatched("Una cuenta que no es de nadie"));
        assertThat(server.lastBody())
                .contains("\"subject\":\"Un account_update de una cuenta sin negocio\"")
                .contains("Una cuenta que no es de nadie");
        notifier.notify(OperatorNotice.accountAmbiguous("Una cuenta de varios"));
        assertThat(server.lastBody())
                .contains("\"subject\":\"Un account_update de una cuenta con varios negocios\"")
                .contains("Una cuenta de varios");

        assertThat(logged).containsExactly("agenda_caida", "numero_desconectado", "numero_reconectado", "cuenta_sin_negocio",
                "cuenta_varios_negocios");
        assertThat(server.requests()).isEqualTo(5);
    }

    /**
     * Lo que faltó el 22/11/2026: el aviso «cuenta sin negocio» no llegó al correo de Pablo y en el log no había forma
     * de saber si Scaleway lo había aceptado. Cada aviso al operador deja ahora su línea, con el id y el estado de Scaleway.
     */
    @Test
    void elAvisoAlOperadorQueSaleDejaEnElLogElIdYElEstadoDeScaleway() {
        server.respond(200, "{\"emails\":[{\"id\":\"9ed0c1f5-2f4b-4f1f-9a57-123456789012\",\"status\":\"new\"}]}");
        EmailOperatorNotifier notifier = new EmailOperatorNotifier(n -> { }, client, "pablo@example.com", Runnable::run);

        List<ILoggingEvent> logs = logsOf(EmailOperatorNotifier.class, () -> {
            notifier.notify(OperatorNotice.accountUnmatched("Una cuenta que no es de nadie"));
            notifier.notify(OperatorNotice.numberDisconnected(WITH_OWNER, "Meta lo ha desconectado"));
        });

        assertThat(logs).extracting(ILoggingEvent::getLevel).containsOnly(Level.INFO);
        assertThat(logs).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Aviso al operador enviado por correo negocio=- tipo=cuenta_sin_negocio correo=9ed0c1f5 estado=new",
                "Aviso al operador enviado por correo negocio=estudio-nora tipo=numero_desconectado correo=9ed0c1f5 estado=new");
        assertThat(logs).extracting(ILoggingEvent::getFormattedMessage)
                .noneMatch(line -> line.contains("pablo@example.com") || line.contains("Una cuenta que no es de nadie"));
    }

    @Test
    void siScalewayFallaElAvisoAlOperadorDejaUnErrorEnElLogYNingunEnviado() {
        server.respond(500, "{}");
        EmailOperatorNotifier notifier = new EmailOperatorNotifier(n -> { }, client, "pablo@example.com", Runnable::run);

        List<ILoggingEvent> logs = logsOf(EmailOperatorNotifier.class,
                () -> notifier.notify(OperatorNotice.accountUnmatched("Una cuenta que no es de nadie")));

        assertThat(logs).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage()).startsWith("No se pudo enviar el aviso al operador negocio=- tipo=cuenta_sin_negocio");
        });
    }

    @Test
    void elAvisoAlNegocioQueSaleTambienDejaElIdYElEstadoDeScaleway() {
        server.respond(200, "{\"emails\":[{\"id\":\"9ed0c1f5-2f4b-4f1f-9a57-123456789012\",\"status\":\"new\"}]}");

        List<ILoggingEvent> logs = logsOf(EmailBusinessNotifier.class,
                () -> new EmailBusinessNotifier((b, n) -> { }, client, Runnable::run, telemetry).notify(WITH_OWNER, NOTICE));

        assertThat(logs).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Aviso enviado por correo negocio=estudio-nora tipo=ia_caida correo=9ed0c1f5 estado=new");
    }

    private static List<ILoggingEvent> logsOf(Class<?> type, Runnable action) {
        Logger logger = (Logger) LoggerFactory.getLogger(type);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            action.run();
        } finally {
            logger.detachAppender(appender);
        }
        return List.copyOf(appender.list);
    }

    @Test
    void siScalewayFallaElAvisoAlOperadorNoRompeLaAtencion() {
        server.respond(500, "{}");

        assertThatCode(() -> new EmailOperatorNotifier(n -> logged.add(n.kind()), client, "pablo@example.com", Runnable::run)
                .notify(OperatorNotice.webChatBudget("Tope del día"))).doesNotThrowAnyException();
        assertThat(logged).containsExactly("tope_chat_web");
    }
}
