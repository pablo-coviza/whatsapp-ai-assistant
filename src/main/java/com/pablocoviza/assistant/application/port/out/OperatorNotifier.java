package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.OperatorNotice;

/**
 * Avisos al operador (Pablo): el presupuesto del negocio al 80 % y al 100 %, la agenda caída, el número de un negocio
 * desconectado o el alta que falla. Cada aviso lleva su asunto.
 */
public interface OperatorNotifier {

    void notify(OperatorNotice notice);
}
