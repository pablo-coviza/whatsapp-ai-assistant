package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ConversationTurn;
import java.time.Instant;
import java.util.List;

/**
 * La memoria de 24 h del asistente con cada contacto: los últimos turnos, para que la IA entienda «¿y el de niño?»
 * después de preguntar por un corte. Va por el seudónimo del contacto; el texto se guarda cifrado y caduca solo
 * (expireAt). Si falla, el asistente contesta sin memoria: nunca tumba la atención.
 */
public interface ConversationRepository {

    /** Los turnos guardados desde since, del más antiguo al más nuevo. Los que no se pueden leer se saltan. */
    List<ConversationTurn> recent(BusinessId business, ContactPseudonym contact, Instant since);

    /**
     * Añade turnos al final y deja la conversación con caducidad en expireAt. Solo se conservan los keepLast
     * últimos: la memoria tiene un tope, no crece con el cliente. Los turnos anteriores a forgetBefore se borran en
     * esa misma escritura: con un contacto que escribe cada pocas horas la caducidad del documento se va renovando,
     * y sin esto un texto (o la transcripción de una nota de voz) seguiría guardado más allá de las 24 h.
     */
    void append(BusinessId business, ContactPseudonym contact, List<ConversationTurn> turns, int keepLast,
            Instant forgetBefore, Instant expireAt);
}
