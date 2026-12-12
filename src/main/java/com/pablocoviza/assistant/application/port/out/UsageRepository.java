package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessMonthlyUsage;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Optional;

/**
 * Contadores de consumo. Los incrementos devuelven el valor nuevo y deben ser
 * atómicos: con varias instancias, la implementación va en un almacén
 * compartido, no en memoria.
 */
public interface UsageRepository {

    int incrementContactMessages(BusinessId business, ContactPseudonym contact, LocalDate day);

    /**
     * Suma respuestas y coste de IA al mes del negocio en una sola escritura y
     * devuelve el total. Una por respuesta: el documento mensual de un negocio
     * es el más disputado.
     */
    BusinessMonthlyUsage addBusinessUsage(BusinessId business, YearMonth month, long replies, BigDecimal aiCost);

    BusinessMonthlyUsage businessUsage(BusinessId business, YearMonth month);

    /**
     * Como addBusinessUsage, para una demo por contacto «demo-…» (docs/demo-por-contacto.md): en la misma escritura suma
     * también lo mismo al total del mes de todas las demos de su negocio base, que es lo que miden el tope de las demos
     * juntas y las respuestas gratis de Meta del número. Devuelve el total de la demo.
     */
    BusinessMonthlyUsage addDemoUsage(BusinessId demo, BusinessId base, YearMonth month, long replies, BigDecimal aiCost);

    /**
     * Suma el coste de transcribir notas de voz al mes del negocio, aparte del de la IA, y devuelve el total. No toca
     * las respuestas ni el coste de IA.
     */
    BusinessMonthlyUsage addBusinessVoiceCost(BusinessId business, YearMonth month, BigDecimal voiceCost);

    /** Como addBusinessVoiceCost, para una demo por contacto: suma también al total del mes de las demos de su base. */
    BusinessMonthlyUsage addDemoVoiceCost(BusinessId demo, BusinessId base, YearMonth month, BigDecimal voiceCost);

    /** Lo de todas las demos por contacto de ese negocio base juntas en el mes, sin lo del propio base. */
    BusinessMonthlyUsage demosUsage(BusinessId base, YearMonth month);

    /**
     * Suma uno al contador de esa clave y devuelve el total. La clave lleva su periodo (la hora o el día): el almacén
     * caduca el contador a los pocos días. Para topes que no son de un contacto (avisos por negocio y hora, enlaces del
     * panel por IP y día).
     */
    int increment(String key);

    /**
     * Suma delta (también negativo, o cero para leer) al contador de esa clave y devuelve el total, en una operación
     * atómica: con varias sumas a la vez, cada una ve un total distinto. Es el mismo contador de increment. Para lo
     * que se reserva antes de gastarlo y se ajusta después: los segundos de audio de un contacto en el día
     * (docs/voz/03-diseno.md, 3.13).
     */
    long add(String key, long delta);

    /** Devuelve true solo la primera vez que se marca esa clave: sirve para avisar una sola vez. */
    boolean markOnce(String key);

    /** Si esa clave ya está marcada, sin marcarla. */
    boolean isMarked(String key);

    /** Quita la marca, si la había: para una marca que es un «en curso» y se suelta al acabar. */
    void unmark(String key);

    /**
     * Una marca con hora, en una sola operación atómica: si no hay marca con esa clave, o la que hay no es
     * posterior a staleBefore, la deja con la hora now y devuelve vacío; si hay una vigente, devuelve su hora sin tocarla. Es la
     * repregunta de una nota de voz que no se entiende (docs/voz/03-diseno.md, 3.8): con dos trozos a la vez, solo uno
     * la crea. Se quita con unmark. El almacén la caduca al día.
     */
    Optional<Instant> stampOnce(String key, Instant now, Instant staleBefore);
}
