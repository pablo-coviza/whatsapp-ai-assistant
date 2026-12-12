package com.pablocoviza.assistant.infrastructure.config;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ByteArrayResource;

/**
 * De la ficha en YAML de un perfil de demo (config/demos/&lt;id&gt;.yml, docs/demo-por-contacto.md) al negocio virtual
 * «demo-&lt;id&gt;». Lee el YAML con el mismo Binder que usa Spring para las fichas, valida las mismas anotaciones y construye
 * el negocio con la misma fábrica (AssistantConfiguration.businessFrom): una demo vale lo que vale una ficha al arrancar.
 *
 * <p>El perfil trae solo lo público del negocio. El número, la cuenta de WhatsApp y quién paga a Meta son los del negocio
 * base: el perfil no puede traer phone-number-id, waba-id, meta-payer, owner-email (una demo no tiene panel ni correo),
 * demo ni agenda.reminders (mandarían una plantilla a un interesado), y su agenda, si la trae, es la de pruebas. Cualquier
 * incumplimiento lanza IllegalArgumentException con un mensaje que dice qué hay que quitar o cambiar; el contenido de la
 * ficha no va en los mensajes.
 *
 * <p>No se resuelven marcadores ${…}: un perfil no puede leer variables de entorno.
 */
final class DemoBusinessFromYaml {

    /** Una ficha de verdad mide unos pocos KB; esto corta un YAML descomunal antes de analizarlo. */
    static final int MAX_YAML_CHARS = 64 * 1024;
    private static final String BUSINESSES = "assistant.businesses";
    private static final String FIRST = BUSINESSES + "[0].";
    /** Los campos de la ficha que el perfil no puede traer, sin guiones ni mayúsculas (el binder admite varias formas). */
    private static final Set<String> FORBIDDEN = Set.of("phonenumberid", "wabaid", "owneremail", "demo", "metapayer");
    private static final Validator VALIDATOR = Validation.buildDefaultValidatorFactory().getValidator();

    private final Business base;
    private final Duration defaultSilence;
    private final String environment;
    private final Predicate<String> hasMetaRates;

    /**
     * base: el negocio de la demo pública, de donde salen el número y la cuenta. defaultSilence y environment, como en
     * AssistantConfiguration.businessFrom. hasMetaRates: si hay tarifa de Meta para un país (código en mayúsculas), como se
     * exige a cada ficha al arrancar.
     */
    DemoBusinessFromYaml(Business base, Duration defaultSilence, String environment, Predicate<String> hasMetaRates) {
        this.base = base;
        this.defaultSilence = defaultSilence;
        this.environment = environment;
        this.hasMetaRates = hasMetaRates;
    }

    Business business(DemoProfile profile) {
        String id = profile.id();
        String name = "El perfil de demo " + id;
        if (profile.yaml().length() > MAX_YAML_CHARS) {
            throw new IllegalArgumentException(name + " es demasiado grande (más de " + MAX_YAML_CHARS / 1024 + " KB)");
        }
        List<PropertySource<?>> sources = load(profile, name);
        rejectForbidden(sources, name);
        AssistantProperties.BusinessConfig ficha = bind(sources, name);
        rejectForbiddenBound(ficha, name);
        if (ficha.id() == null || !id.equals(ficha.id())) {
            throw new IllegalArgumentException(name + " tiene un id distinto: el id de la ficha tiene que ser «" + id
                    + "», el del perfil");
        }
        if (ficha.agenda() != null && !AgendaSettingsFromConfig.TEST_AGENDA.equals(ficha.agenda().type())) {
            throw new IllegalArgumentException(name + " tiene una agenda que no es de pruebas: solo vale agenda.type: "
                    + AgendaSettingsFromConfig.TEST_AGENDA);
        }
        // Lo que ya no depende del perfil: el número y la cuenta de la base, el pago a Meta, sin correo ni app de
        // WhatsApp (una demo no manda avisos) y marcado como demo para que su agenda de pruebas pueda arrancar en
        // producción.
        AssistantProperties.BusinessConfig forced = new AssistantProperties.BusinessConfig(
                profile.businessId().value(), ficha.name(), base.phoneNumberId(), base.wabaId(), ficha.instructions(),
                ficha.fallbackReply(), null, ficha.silenceAfterBusinessReply(), ficha.agenda(), true, ficha.country(),
                "pablo", ficha.hours(), ficha.closedDates(), false);
        validate(forced, name);
        try {
            Business business = AssistantConfiguration.businessFrom(forced, defaultSilence, environment);
            if (!hasMetaRates.test(business.country())) {
                throw new IllegalArgumentException("falta la tarifa de Meta del país " + business.country()
                        + " en assistant.pricing.meta-rates");
            }
            return business;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(name + " no es válido: " + e.getMessage(), e);
        }
    }

    private static List<PropertySource<?>> load(DemoProfile profile, String name) {
        List<PropertySource<?>> sources;
        try {
            sources = new YamlPropertySourceLoader().load("demo-" + profile.id(),
                    new ByteArrayResource(profile.yaml().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // Sin el mensaje del analizador de YAML: cita la línea del fallo, con trozos de la ficha.
            throw new IllegalArgumentException(name + " no es un YAML válido", e);
        }
        if (sources.size() != 1) {
            throw new IllegalArgumentException(name + (sources.isEmpty() ? " está vacío" : " tiene varios documentos YAML")
                    + ": tiene que ser una ficha con un solo negocio en assistant.businesses");
        }
        return sources;
    }

    /** Ni el número, ni la cuenta, ni el pago, ni el correo, ni demo, ni los recordatorios de la agenda: son de la base. */
    private static void rejectForbidden(List<PropertySource<?>> sources, String name) {
        for (PropertySource<?> source : sources) {
            if (!(source instanceof EnumerablePropertySource<?> enumerable)) {
                continue;
            }
            for (String property : enumerable.getPropertyNames()) {
                if (!property.startsWith(FIRST)) {
                    continue;
                }
                String[] path = property.substring(FIRST.length()).split("[.\\[]");
                String field = canonical(path[0]);
                if (FORBIDDEN.contains(field)) {
                    throw new IllegalArgumentException(name + " no puede traer " + kebab(path[0]) + ": " + reason(field));
                }
                if (field.equals("agenda") && path.length > 1 && canonical(path[1]).equals("reminders")) {
                    throw new IllegalArgumentException(name + " no puede traer agenda.reminders: una demo no manda"
                            + " recordatorios, que serían una plantilla al interesado al día siguiente");
                }
            }
        }
    }

    /**
     * Lo mismo, pero sobre la ficha ya enlazada: el binder de Spring casa los nombres ignorando cualquier carácter que no
     * sea una letra o un número («re@minders» llega a agenda.reminders), y la guarda de arriba solo conoce guiones y
     * guiones bajos. Lo que el perfil no puede traer se mira aquí por su valor, sea cual sea la forma de la clave. demo es
     * un boolean: «demo: false» no se distingue de no ponerlo y el valor forzado lo deja igual.
     */
    private static void rejectForbiddenBound(AssistantProperties.BusinessConfig ficha, String name) {
        if (ficha.phoneNumberId() != null) {
            throw new IllegalArgumentException(name + " no puede traer phone-number-id: " + reason("phonenumberid"));
        }
        if (ficha.wabaId() != null) {
            throw new IllegalArgumentException(name + " no puede traer waba-id: " + reason("wabaid"));
        }
        if (ficha.ownerEmail() != null) {
            throw new IllegalArgumentException(name + " no puede traer owner-email: " + reason("owneremail"));
        }
        if (ficha.metaPayer() != null) {
            throw new IllegalArgumentException(name + " no puede traer meta-payer: " + reason("metapayer"));
        }
        if (ficha.demo()) {
            throw new IllegalArgumentException(name + " no puede traer demo: " + reason("demo"));
        }
        if (ficha.agenda() != null && ficha.agenda().reminders() != null) {
            throw new IllegalArgumentException(name + " no puede traer agenda.reminders: una demo no manda"
                    + " recordatorios, que serían una plantilla al interesado al día siguiente");
        }
    }

    private static String reason(String field) {
        return switch (field) {
            case "phonenumberid" -> "el número es el del negocio base de la demo";
            case "wabaid" -> "la cuenta de WhatsApp es la del negocio base de la demo";
            case "owneremail" -> "una demo no tiene panel ni avisos por correo";
            case "metapayer" -> "los mensajes de una demo los paga Pablo";
            default -> "el perfil no marca el negocio base de la demo, que es el de las fichas";
        };
    }

    /** El nombre del campo como se escribe en una ficha (con guiones), para el mensaje. */
    private static String kebab(String raw) {
        return raw.replaceAll("([a-z])([A-Z])", "$1-$2").replace('_', '-').toLowerCase(Locale.ROOT);
    }

    private static String canonical(String raw) {
        return raw.replace("-", "").replace("_", "").toLowerCase(Locale.ROOT);
    }

    private static AssistantProperties.BusinessConfig bind(List<PropertySource<?>> sources, String name) {
        List<AssistantProperties.BusinessConfig> businesses;
        try {
            // Sin resolvedor de marcadores: un ${…} se queda como texto y no lee el entorno.
            businesses = new Binder(ConfigurationPropertySources.from(sources))
                    .bind(BUSINESSES, Bindable.listOf(AssistantProperties.BusinessConfig.class))
                    .orElse(List.of());
        } catch (RuntimeException e) {
            // Sin el mensaje del binder: lleva el valor que no pudo convertir.
            throw new IllegalArgumentException(name + " no se puede leer como ficha: algún campo no tiene el formato"
                    + " esperado (una duración, una fecha, una lista…)", e);
        }
        if (businesses.size() != 1) {
            throw new IllegalArgumentException(name + " tiene que traer un solo negocio en assistant.businesses, y trae "
                    + businesses.size());
        }
        return businesses.getFirst();
    }

    /** Las mismas anotaciones que Spring comprueba al arrancar (@NotBlank, @Min, @Valid en la agenda…). */
    private static void validate(AssistantProperties.BusinessConfig forced, String name) {
        Set<ConstraintViolation<AssistantProperties.BusinessConfig>> violations = VALIDATOR.validate(forced);
        if (!violations.isEmpty()) {
            String detail = violations.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .sorted()
                    .reduce((a, b) -> a + "; " + b)
                    .orElse("");
            throw new IllegalArgumentException(name + " no valida: " + detail);
        }
    }
}
