package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.PendingQuestionRepository;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactId;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.ExcludedContact;
import com.pablocoviza.assistant.domain.model.PendingQuestion;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Apunta a un cliente como consulta pendiente en el panel del negocio, con su teléfono (cifrado en Firestore) para
 * poder escribirle desde allí. Sin texto: lo que preguntó se lee de la memoria de 24 h mientras siga en ella. Es un
 * refuerzo del aviso por correo: si falla, la atención sigue, y el aviso sabe que no ha quedado (decidido por Pablo el
 * 21/11/2026 para el fallo, la IA caída y la cita sin comprobar). Nunca para un tema de salud (I10).
 */
public final class PanelQuestions {

    private static final Logger log = LoggerFactory.getLogger(PanelQuestions.class);

    private PanelQuestions() {
    }

    /** true si la consulta ha quedado apuntada. */
    public static boolean register(PendingQuestionRepository questions, Business business, ContactPseudonym contact,
            ContactId phone, Instant now) {
        if (questions == null || contact == null || phone == null) {
            return false;
        }
        try {
            questions.create(new PendingQuestion(RandomId.next(), business.id(), contact, ExcludedContact.hintOf(phone),
                    phone, now, PendingQuestion.Status.PENDIENTE));
            return true;
        } catch (RuntimeException e) {
            log.warn("No se pudo apuntar la consulta pendiente: {}", SafeErrors.describe(e));
            return false;
        }
    }

    /**
     * Lo mismo, solo si el negocio tiene panel: entra con su correo, así que sin correo (una demo por contacto) no hay
     * nadie que la vea.
     */
    public static boolean registerIfPanel(PendingQuestionRepository questions, Business business,
            ContactPseudonym contact, ContactId phone, Instant now) {
        return business.ownerEmailAddress().isPresent() && register(questions, business, contact, phone, now);
    }
}
