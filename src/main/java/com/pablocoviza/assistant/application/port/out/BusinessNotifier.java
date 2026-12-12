package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessNotice;

/** Avisos al negocio: posible abuso de un contacto, mensaje con retraso, IA caída. */
public interface BusinessNotifier {

    void notify(Business business, BusinessNotice notice);
}
