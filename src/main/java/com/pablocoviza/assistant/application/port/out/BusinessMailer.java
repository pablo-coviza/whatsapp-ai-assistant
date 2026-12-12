package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.Business;

/**
 * Un correo al negocio con resultado (a diferencia de los avisos, que salen en otro hilo y se tragan sus fallos): el
 * enlace del panel. Si falla, lanza una RuntimeException y quien llama lo dice.
 */
public interface BusinessMailer {

    /** to: la dirección del negocio; subject y text, el correo. */
    void send(Business business, String to, String subject, String text);
}
