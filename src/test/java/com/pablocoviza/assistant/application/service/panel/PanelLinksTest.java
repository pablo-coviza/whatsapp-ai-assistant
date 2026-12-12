package com.pablocoviza.assistant.application.service.panel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pablocoviza.assistant.application.service.Invitations;
import com.pablocoviza.assistant.application.service.panel.PanelLinks.Kind;
import com.pablocoviza.assistant.application.service.panel.PanelLinks.Token;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.support.TestPrivacyKeys;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Los tokens del panel (docs/panel-negocio.md, 2): vector fijo, otra clave, otro tipo, caducidad y uso único. */
class PanelLinksTest {

    private static final BusinessId CENTRO = new BusinessId("barberia-centro");
    private static final Instant EXPIRES = Instant.ofEpochSecond(1_762_000_000L);
    /** Con la clave de 32 bytes 0x07 y el nonce fijo: si cambia la firma, cambia el formato y hay que mirarlo. */
    static final String VECTOR = "p1.barberia-centro.1762000000.AAAAAAAAAAA.";

    private final PanelLinks links = new PanelLinks(TestPrivacyKeys.key(7));

    @Test
    void firmaDeFormaFijaYSeRelee() {
        String token = links.create(Kind.LINK, CENTRO, EXPIRES, "AAAAAAAAAAA");

        assertThat(token).startsWith(VECTOR).hasSize(VECTOR.length() + 43);
        assertThat(links.create(Kind.LINK, CENTRO, EXPIRES, "AAAAAAAAAAA")).as("determinista").isEqualTo(token);
        assertThat(links.parse(Kind.LINK, token)).contains(new Token(Kind.LINK, CENTRO, EXPIRES, "AAAAAAAAAAA"));
        assertThat(links.parse(Kind.LINK, " " + token + "\n")).as("con espacios alrededor").isPresent();
    }

    @Test
    void unEnlaceYUnaSesionNuevosLlevanUnNonceDistintoCadaVez() {
        String first = links.link(CENTRO, EXPIRES);
        String second = links.link(CENTRO, EXPIRES);
        String session = links.session(CENTRO, EXPIRES);

        assertThat(first).isNotEqualTo(second).startsWith("p1.barberia-centro.");
        assertThat(session).startsWith("s1.barberia-centro.");
        Token parsed = links.parse(Kind.LINK, first).orElseThrow();
        assertThat(parsed.business()).isEqualTo(CENTRO);
        assertThat(parsed.expiresAt()).isEqualTo(EXPIRES);
        assertThat(parsed.expired(EXPIRES.minusSeconds(1))).isFalse();
        assertThat(parsed.expired(EXPIRES)).isTrue();
        assertThat(parsed.usageKey()).isEqualTo("panel:barberia-centro:" + parsed.nonce());
        assertThat(links.parse(Kind.SESSION, session)).get().extracting(Token::kind).isEqualTo(Kind.SESSION);
    }

    @Test
    void unEnlaceNoValeComoSesionNiAlReves() {
        String link = links.link(CENTRO, EXPIRES);
        String session = links.session(CENTRO, EXPIRES);

        assertThat(links.parse(Kind.SESSION, link)).isEmpty();
        assertThat(links.parse(Kind.LINK, session)).isEmpty();
        // Ni cambiando el prefijo: la firma cubre el prefijo.
        assertThat(links.parse(Kind.SESSION, "s1" + link.substring(2))).isEmpty();
    }

    @Test
    void unaInvitacionDeAltaNoValeComoEnlaceDelPanel() {
        String invitation = new Invitations(TestPrivacyKeys.key(7)).create(CENTRO, "ES", EXPIRES);

        assertThat(links.parse(Kind.LINK, invitation)).isEmpty();
        assertThat(links.parse(Kind.SESSION, invitation)).isEmpty();
    }

    @Test
    void rechazaOtraClaveYCualquierCambio() {
        String token = links.create(Kind.LINK, CENTRO, EXPIRES, "AAAAAAAAAAA");

        assertThat(new PanelLinks(TestPrivacyKeys.key(8)).parse(Kind.LINK, token)).isEmpty();
        assertThat(links.parse(Kind.LINK, token.replace("barberia-centro", "barberia-centr"))).isEmpty();
        assertThat(links.parse(Kind.LINK, token.replace("1762000000", "1792000000"))).isEmpty();
        assertThat(links.parse(Kind.LINK, token.substring(0, token.length() - 20) + "Z" + token.substring(token.length() - 19))).isEmpty();
        assertThat(links.parse(Kind.LINK, "")).isEmpty();
        assertThat(links.parse(Kind.LINK, null)).isEmpty();
        assertThat(links.parse(Kind.LINK, "cualquier cosa")).isEmpty();
    }

    @Test
    void laClaveTieneQueTener32Bytes() {
        assertThatThrownBy(() -> new PanelLinks(new byte[31])).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PanelLinks(null)).isInstanceOf(IllegalArgumentException.class);
    }
}
