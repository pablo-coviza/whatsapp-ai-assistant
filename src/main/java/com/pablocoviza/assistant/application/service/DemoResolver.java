package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.out.DemoLinkRepository;
import com.pablocoviza.assistant.application.settings.DemoSettings;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.ContactPseudonym;
import com.pablocoviza.assistant.domain.model.DemoProfile;
import com.pablocoviza.assistant.domain.model.HandoffReason;
import java.time.Instant;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * La demo por contacto (docs/demo-por-contacto.md): en el número del negocio base (el de la demo pública), quien manda
 * un texto con «DEMO-&lt;id&gt;» queda vinculado a ese perfil durante un tiempo y se le atiende como si el negocio fuera
 * «demo-&lt;id&gt;». Solo actúa cuando el negocio es el base: para cualquier otro, y con la demo apagada, no interviene. El
 * vínculo se guarda con el seudónimo que el contacto tiene en el negocio base; nunca el teléfono.
 */
public class DemoResolver {

    /**
     * El código, en cualquier sitio del texto: el enlace de la demo lo deja escrito detrás de una frase («Hola, quiero ver
     * mi demo: DEMO-peluqueria-lola-k7q3x9»), y así vale aunque el negocio lo toque. Sin letras ni cifras pegadas delante
     * («midemo-x» no es un código) ni detrás; el id acaba donde acaban las letras, cifras y guiones sueltos, así que «demo-
     * lola-k7q3x9.» o «demo-lola-k7q3x9)» llevan el código entero. No retrocede: lo que casa es lo que lee de corrido.
     */
    private static final Pattern CODE = Pattern.compile(
            "(?<![\\p{L}\\p{N}])demo-([a-z][a-z0-9]*(?:-[a-z0-9]+)*)(?![\\p{L}\\p{N}])", Pattern.CASE_INSENSITIVE);
    /** Un mensaje de WhatsApp mide 4.096 caracteres como mucho; lo más largo ni se mira. */
    private static final int MAX_TEXT_CHARS = 4096;

    private final DemoSettings settings;
    private final DemoProfiles profiles;
    private final DemoLinkRepository links;

    public DemoResolver(DemoSettings settings, DemoProfiles profiles, DemoLinkRepository links) {
        this.settings = settings;
        this.profiles = profiles;
        this.links = links;
    }

    /** Si la demo por contacto actúa en este negocio: está encendida y es el negocio base. */
    public boolean appliesTo(Business business) {
        return settings.enabled() && settings.baseBusiness().equals(business.id());
    }

    /**
     * El id del perfil si el texto lleva un código «DEMO-&lt;id&gt;» (sin distinguir mayúsculas, solo o dentro de una
     * frase); si no, vacío. Con varios, el primero.
     */
    public Optional<String> codeIn(String text) {
        if (text == null || text.length() > MAX_TEXT_CHARS) {
            return Optional.empty();
        }
        Matcher matcher = CODE.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        String id = matcher.group(1).toLowerCase(Locale.ROOT);
        return DemoProfile.isValidId(id) ? Optional.of(id) : Optional.empty();
    }

    /**
     * El negocio virtual de ese perfil, si existe, no ha caducado y valida; vacío si no, o si el negocio no es el base.
     */
    public Optional<Business> profile(Business base, String id) {
        return appliesTo(base) ? profiles.business(id) : Optional.empty();
    }

    /**
     * El negocio virtual al que está vinculado el contacto ahora, si hay vínculo vigente y su perfil sigue existiendo, sin
     * caducar, y valida; si no, vacío y se le atiende como al negocio base. p0 es su seudónimo en el negocio base.
     */
    public Optional<Business> linked(Business base, ContactPseudonym p0, Instant now) {
        if (!appliesTo(base)) {
            return Optional.empty();
        }
        return links.demoOf(base.id(), p0, now)
                .filter(DemoProfile::isValidId)
                .flatMap(profiles::business);
    }

    /** Vincula al contacto con ese perfil hasta now más el tiempo de vínculo. Solo en el negocio base. */
    public void link(Business base, ContactPseudonym p0, String id, Instant now) {
        if (!appliesTo(base)) {
            return;
        }
        links.link(base.id(), p0, id, now.plus(settings.linkTtl()));
    }

    /** El saludo fijo con el que se contesta al código: el que invita a pedir una cita solo si la demo tiene agenda. */
    public String greeting(Business demo) {
        return settings.greeting(demo.agenda() != null);
    }

    /** Lo que la demo contesta cuando la IA no lo sabe o el validador para su respuesta, en vez de callarse. */
    public String unknownReply() {
        return settings.unknownReply();
    }

    /** Lo que la demo contesta a quien, en un negocio de verdad, pasaría al negocio por ese motivo, en vez de callarse. */
    public String handoffReply(HandoffReason reason) {
        return settings.handoffReply(reason);
    }
}
