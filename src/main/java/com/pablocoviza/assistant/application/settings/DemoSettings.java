package com.pablocoviza.assistant.application.settings;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Objects;

/**
 * La demo por contacto (docs/demo-por-contacto.md). baseBusiness: el negocio de la demo pública, el único con
 * {@code demo: true} en las fichas; null si no hay ninguno, y entonces la demo por contacto está apagada. linkTtl:
 * cuánto dura el vínculo de un contacto con su demo. greeting: el saludo fijo con el que se contesta al código;
 * greetingWithAgenda, el mismo saludo cuando la ficha de la demo lleva agenda: solo ese puede invitar a pedir una cita
 * (una demo sin agenda, como una autoescuela, no la reserva).
 *
 * <p>El gasto (decidido por Pablo el 5/11/2026: «2 € al mes por demo, 20 € al mes entre todas, y cada perfil de demo deja
 * de funcionar a los 30 días de subirlo»). monthlyBudgetEur: el presupuesto del mes de cada demo «demo-…», con el modo
 * corto al 100 % y el tope duro al mismo porcentaje que el de un negocio (assistant.quotas.hard-cut-percent).
 * totalMonthlyBudgetEur: lo que pueden gastar en el mes todas las demos juntas con el negocio base; pasado eso, todas
 * contestan la respuesta fija hasta el día 1. profileTtl: cuánto vale un perfil desde que se subió (su updatedAt);
 * pasado ese tiempo es como si se hubiera borrado, y subirlo otra vez lo renueva.
 *
 * <p>Los otros cuatro textos son lo que una demo contesta donde un negocio de verdad pasaría el mensaje al negocio y se
 * callaría: en una demo no hay nadie detrás (quien la prueba es el propio negocio interesado), así que el asistente cuenta
 * qué haría de verdad y sigue contestando. unknownReply, cuando la IA no lo sabe o el validador para su respuesta;
 * handoffReply, a quien escribe PERSONA o con malas formas; handoffReplyComplaint, a quien se queja; handoffReplyHealth,
 * a quien toca un tema de salud. En los cuatro, {negocio} se cambia por el nombre del negocio de la demo. Vacíos, los
 * textos por defecto de aquí.
 */
public record DemoSettings(BusinessId baseBusiness, Duration linkTtl, String greeting, String greetingWithAgenda,
        String unknownReply, String handoffReply, String handoffReplyComplaint, String handoffReplyHealth,
        BigDecimal monthlyBudgetEur, BigDecimal totalMonthlyBudgetEur, Duration profileTtl) {

    /** Un vínculo es un dato por contacto: no puede durar más que esto. */
    public static final Duration MAX_LINK_TTL = Duration.ofDays(30);
    /** Los de application.yml, para los tests que no hablan del gasto. */
    public static final BigDecimal DEFAULT_MONTHLY_BUDGET_EUR = new BigDecimal("2");
    public static final BigDecimal DEFAULT_TOTAL_MONTHLY_BUDGET_EUR = new BigDecimal("20");
    public static final Duration DEFAULT_PROFILE_TTL = Duration.ofDays(30);

    public static final String DEFAULT_UNKNOWN_REPLY = "Esto no lo sé seguro y prefiero no inventármelo. En el asistente de"
            + " verdad, esta pregunta te llegaría por correo y yo me callaría en este chat hasta que contestaras tú. Como es una"
            + " demo, sigo aquí: pregúntame otra cosa.";
    public static final String DEFAULT_HANDOFF_REPLY = "En el asistente de verdad, aquí te avisaría por correo y me callaría"
            + " en este chat hasta que contestaras tú. Como es una demo, sigo aquí: pregúntame lo que quieras.";
    public static final String DEFAULT_HANDOFF_REPLY_COMPLAINT = "Siento que haya pasado eso. En el asistente de verdad, aquí"
            + " te avisaría por correo para que lo mirara una persona y me callaría en este chat. Como es una demo, sigo aquí.";
    public static final String DEFAULT_HANDOFF_REPLY_HEALTH = "Esto es mejor que lo conteste una persona, no yo. En el"
            + " asistente de verdad, aquí te avisaría por correo y me callaría en este chat. Como es una demo, sigo aquí:"
            + " pregúntame otra cosa.";

    public DemoSettings {
        Objects.requireNonNull(linkTtl, "linkTtl");
        Objects.requireNonNull(greeting, "greeting");
        Objects.requireNonNull(greetingWithAgenda, "greetingWithAgenda");
        Objects.requireNonNull(monthlyBudgetEur, "monthlyBudgetEur");
        Objects.requireNonNull(totalMonthlyBudgetEur, "totalMonthlyBudgetEur");
        Objects.requireNonNull(profileTtl, "profileTtl");
        if (linkTtl.isZero() || linkTtl.isNegative() || linkTtl.compareTo(MAX_LINK_TTL) > 0) {
            throw new IllegalArgumentException("assistant.demo.link-ttl debe ser positivo y de " + MAX_LINK_TTL.toDays()
                    + " días como mucho");
        }
        if (monthlyBudgetEur.signum() <= 0) {
            throw new IllegalArgumentException("assistant.demo.monthly-budget-eur debe ser positivo");
        }
        if (totalMonthlyBudgetEur.compareTo(monthlyBudgetEur) < 0) {
            throw new IllegalArgumentException("assistant.demo.total-monthly-budget-eur no puede ser menor que"
                    + " assistant.demo.monthly-budget-eur: es lo de todas las demos juntas");
        }
        if (profileTtl.isZero() || profileTtl.isNegative()) {
            throw new IllegalArgumentException("assistant.demo.profile-ttl debe ser positivo");
        }
        greeting = greeting.strip();
        if (greeting.isEmpty()) {
            throw new IllegalArgumentException("assistant.demo.greeting no puede estar vacío");
        }
        greetingWithAgenda = greetingWithAgenda.strip();
        if (greetingWithAgenda.isEmpty()) {
            throw new IllegalArgumentException("assistant.demo.greeting-with-agenda no puede estar vacío");
        }
        unknownReply = orDefault(unknownReply, DEFAULT_UNKNOWN_REPLY);
        handoffReply = orDefault(handoffReply, DEFAULT_HANDOFF_REPLY);
        handoffReplyComplaint = orDefault(handoffReplyComplaint, DEFAULT_HANDOFF_REPLY_COMPLAINT);
        handoffReplyHealth = orDefault(handoffReplyHealth, DEFAULT_HANDOFF_REPLY_HEALTH);
    }

    /** Con los textos por defecto y el gasto y la caducidad de application.yml. */
    public DemoSettings(BusinessId baseBusiness, Duration linkTtl, String greeting, String greetingWithAgenda) {
        this(baseBusiness, linkTtl, greeting, greetingWithAgenda, null, null, null, null, DEFAULT_MONTHLY_BUDGET_EUR,
                DEFAULT_TOTAL_MONTHLY_BUDGET_EUR, DEFAULT_PROFILE_TTL);
    }

    /** Como el anterior, con el mismo saludo haya o no agenda: para lo que no habla del saludo. */
    public DemoSettings(BusinessId baseBusiness, Duration linkTtl, String greeting) {
        this(baseBusiness, linkTtl, greeting, greeting);
    }

    /** El saludo con el que se contesta al código: el que puede invitar a pedir una cita solo si la demo tiene agenda. */
    public String greeting(boolean withAgenda) {
        return withAgenda ? greetingWithAgenda : greeting;
    }

    public boolean enabled() {
        return baseBusiness != null;
    }

    /**
     * Si ese negocio es una demo por contacto, el negocio virtual «demo-…» de un perfil. Con la demo encendida ningún
     * negocio de las fichas puede llamarse así (AssistantConfiguration.demoSettings), así que basta el prefijo.
     */
    public boolean isDemo(BusinessId business) {
        return enabled() && business.value().startsWith(DemoProfile.BUSINESS_PREFIX);
    }

    /** Si ese negocio contesta por el número de la demo: el negocio base o una de sus demos. */
    public boolean onDemoNumber(BusinessId business) {
        return enabled() && (baseBusiness.equals(business) || isDemo(business));
    }

    /** Lo que la demo contesta a quien, en un negocio de verdad, pasaría al negocio por ese motivo. */
    public String handoffReply(HandoffReason reason) {
        return switch (reason) {
            case QUEJA -> handoffReplyComplaint;
            case SALUD -> handoffReplyHealth;
            case PERSONA, INSULTO -> handoffReply;
        };
    }

    private static String orDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.strip();
    }
}
