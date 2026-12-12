package com.pablocoviza.assistant.driven.notification;

import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.application.service.SafeErrors;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import com.pablocoviza.assistant.driven.email.EmailBodies;
import com.pablocoviza.assistant.driven.email.ScalewayEmailClient;
import java.util.concurrent.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Avisos al operador: al log y a su correo, con el asunto de cada aviso, en otro hilo. Cada correo deja su línea en el
 * log, salga bien (con el principio del id y el estado que contesta Scaleway) o mal: el 22/11/2026 un aviso no llegó
 * al correo de Pablo y, sin la línea del que sale bien, no se pudo saber si Scaleway lo había aceptado.
 */
public class EmailOperatorNotifier implements OperatorNotifier {

    private static final Logger log = LoggerFactory.getLogger(EmailOperatorNotifier.class);

    private final OperatorNotifier logNotifier;
    private final ScalewayEmailClient email;
    private final String operatorAddress;
    private final Executor executor;

    public EmailOperatorNotifier(OperatorNotifier logNotifier, ScalewayEmailClient email, String operatorAddress,
            Executor executor) {
        this.logNotifier = logNotifier;
        this.email = email;
        this.operatorAddress = operatorAddress;
        this.executor = executor;
    }

    @Override
    public void notify(OperatorNotice notice) {
        logNotifier.notify(notice);
        executor.execute(() -> {
            try {
                ScalewayEmailClient.Receipt receipt = email.send(new ScalewayEmailClient.Email(operatorAddress,
                        "Asistente WhatsApp", notice.subject(), EmailBodies.text(notice.text()), EmailBodies.html(notice.text())));
                log.info("Aviso al operador enviado por correo negocio={} tipo={} correo={} estado={}",
                        notice.business() == null ? "-" : notice.business().value(), notice.kind(), receipt.id(),
                        receipt.status());
            } catch (RuntimeException e) {
                log.error("No se pudo enviar el aviso al operador negocio={} tipo={}: {}",
                        notice.business() == null ? "-" : notice.business().value(), notice.kind(),
                        SafeErrors.describe(e));
            }
        });
    }
}
