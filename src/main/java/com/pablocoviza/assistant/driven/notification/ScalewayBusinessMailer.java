package com.pablocoviza.assistant.driven.notification;

import com.pablocoviza.assistant.application.port.out.BusinessMailer;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.driven.email.EmailBodies;
import com.pablocoviza.assistant.driven.email.ScalewayEmailClient;

/** Un correo al negocio con Scaleway, en el mismo hilo y con resultado: el enlace del panel. */
public class ScalewayBusinessMailer implements BusinessMailer {

    private final ScalewayEmailClient email;

    public ScalewayBusinessMailer(ScalewayEmailClient email) {
        this.email = email;
    }

    @Override
    public void send(Business business, String to, String subject, String text) {
        email.send(new ScalewayEmailClient.Email(to, "Asistente de " + business.name(), subject,
                EmailBodies.text(text), EmailBodies.html(text)));
    }
}
