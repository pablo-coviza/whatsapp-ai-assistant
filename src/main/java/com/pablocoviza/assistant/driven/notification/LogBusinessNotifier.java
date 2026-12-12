package com.pablocoviza.assistant.driven.notification;

import com.pablocoviza.assistant.application.port.out.BusinessNotifier;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * El aviso queda en el log con nivel WARN para poner una alerta encima (Cloud
 * Logging), con el tipo y el seudónimo del contacto. Con el correo encendido,
 * EmailBusinessNotifier lo usa y además se lo manda al negocio.
 */
public class LogBusinessNotifier implements BusinessNotifier {

    private static final Logger log = LoggerFactory.getLogger(LogBusinessNotifier.class);

    @Override
    public void notify(Business business, BusinessNotice notice) {
        log.warn("AVISO_NEGOCIO negocio={} tipo={} contacto={}", business.id().value(), notice.kind(), notice.pseudonym());
    }
}
