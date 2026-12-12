package com.pablocoviza.assistant.driven.notification;

import com.pablocoviza.assistant.application.port.out.OperatorNotifier;
import com.pablocoviza.assistant.domain.model.OperatorNotice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Avisos al operador, en el log para una alerta de Cloud Logging: negocio (o -) y tipo, y el texto. */
public class LogOperatorNotifier implements OperatorNotifier {

    private static final Logger log = LoggerFactory.getLogger(LogOperatorNotifier.class);

    @Override
    public void notify(OperatorNotice notice) {
        log.warn("AVISO_OPERADOR negocio={} tipo={} {}",
                notice.business() == null ? "-" : notice.business().value(), notice.kind(), notice.text());
    }
}
