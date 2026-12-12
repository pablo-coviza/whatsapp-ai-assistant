package com.pablocoviza.assistant.driven.notification;

import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailResult;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.NoticeEmailed;
import com.pablocoviza.assistant.domain.model.AnswerPlace;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import com.pablocoviza.assistant.driven.email.EmailBodies;
import com.pablocoviza.assistant.driven.email.ScalewayEmailClient;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Aviso real al negocio: queda en el log, como antes, y se le manda por
 * correo si el negocio tiene ownerEmail. El correo sale en otro hilo para no
 * retrasar la respuesta al cliente, y si falla solo se registra la clase del
 * error. El log nunca lleva la dirección de correo. Cada correo deja un evento aviso_negocio (enviado o error): un
 * aviso que no llega lo ve la alerta «Avisos al negocio sin entregar», no solo el log (revisión del 29/10/2026).
 */
public class EmailBusinessNotifier implements BusinessNotifier {

    private static final Logger log = LoggerFactory.getLogger(EmailBusinessNotifier.class);

    private final BusinessNotifier logNotifier;
    private final ScalewayEmailClient email;
    private final Executor executor;
    private final AttentionTelemetry telemetry;
    private final String panelAddress;

    /**
     * panelAddress: la dirección del panel tal como se escribe en el correo («pablocoviza.com/panel»), o null si este
     * entorno no tiene: con ella, los avisos que dejan una consulta en el panel mandan al negocio ahí (AnswerPlace).
     */
    public EmailBusinessNotifier(BusinessNotifier logNotifier, ScalewayEmailClient email, Executor executor,
            AttentionTelemetry telemetry, String panelAddress) {
        this.logNotifier = logNotifier;
        this.email = email;
        this.executor = executor;
        this.telemetry = telemetry;
        this.panelAddress = panelAddress;
    }

    public EmailBusinessNotifier(BusinessNotifier logNotifier, ScalewayEmailClient email, Executor executor,
            AttentionTelemetry telemetry) {
        this(logNotifier, email, executor, telemetry, null);
    }

    @Override
    public void notify(Business business, BusinessNotice notice) {
        logNotifier.notify(business, notice);
        business.ownerEmailAddress().ifPresent(to -> executor.execute(() -> send(business, notice, to)));
    }

    private void send(Business business, BusinessNotice notice, String to) {
        try {
            String text = notice.ownerText(new AnswerPlace(business.whatsappApp(), panelAddress));
            ScalewayEmailClient.Receipt receipt = email.send(new ScalewayEmailClient.Email(to,
                    "Asistente de " + business.name(), notice.ownerSubject(), EmailBodies.text(text), EmailBodies.html(text)));
            log.info("Aviso enviado por correo negocio={} tipo={} correo={} estado={}", business.id().value(), notice.kind(),
                    receipt.id(), receipt.status());
            telemetry.record(new NoticeEmailed(business.id(), notice.kind(), NoticeEmailResult.ENVIADO));
        } catch (RuntimeException e) {
            log.error("No se pudo enviar el aviso por correo negocio={} tipo={}: {}",
                    business.id().value(), notice.kind(), SafeErrors.describe(e));
            telemetry.record(new NoticeEmailed(business.id(), notice.kind(), NoticeEmailResult.ERROR));
        }
    }
}
