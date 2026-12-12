package com.pablocoviza.assistant.driven.whatsapp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A qué direcciones se manda el token del número para bajar un audio: solo https y solo a los dominios de Meta. */
class MetaMediaUrlsTest {

    private final MetaMediaUrls urls = new MetaMediaUrls(List.of("lookaside.fbsbx.com", "fbcdn.net"));

    @ParameterizedTest
    @ValueSource(strings = {
            "https://lookaside.fbsbx.com/whatsapp_business/attachments/?mid=1&ext=2&hash=abc",
            "https://LOOKASIDE.FBSBX.COM/x",
            "https://lookaside.fbsbx.com:443/x",
            "https://scontent.xx.fbcdn.net/v/t1/audio.ogg"})
    void aceptaHttpsEnUnDominioDeLaListaOEnUnoQueCuelgaDeEl(String url) {
        assertThat(urls.allowed(URI.create(url))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://lookaside.fbsbx.com/x",
            "ftp://lookaside.fbsbx.com/x",
            "https://fbsbx.com/x",
            "https://lookaside.fbsbx.com.atacante.example/x",
            "https://milookaside.fbsbx.com/x",
            "https://atacante.example/lookaside.fbsbx.com",
            "https://lookaside.fbsbx.com@atacante.example/x",
            "https://usuario:clave@lookaside.fbsbx.com/x",
            "https://lookaside.fbsbx.com:8443/x",
            "https://127.0.0.1/x",
            "https://[::1]/x",
            "https:///x",
            "//lookaside.fbsbx.com/x",
            "/whatsapp_business/attachments/?mid=1",
            "https://lookaside.fbsbx.com./x"})
    void rechazaLoDemas(String url) {
        assertThat(urls.allowed(URI.create(url))).isFalse();
    }

    @Test
    void sinDireccionNoHayNadaQueAceptar() {
        assertThat(urls.allowed(null)).isFalse();
    }

    /** Para el log, solo las dos últimas partes del dominio: nunca la dirección ni su ruta. */
    @Test
    void delDominioSoloSeEnsenanSusDosUltimasPartes() {
        assertThat(MetaMediaUrls.domainForLog(URI.create("https://media-mad1-1.cdn.whatsapp.net/v/t62/secreto?oh=x"))).isEqualTo("whatsapp.net");
        assertThat(MetaMediaUrls.domainForLog(URI.create("https://127.0.0.1/x"))).isEqualTo("otro");
        assertThat(MetaMediaUrls.domainForLog(URI.create("/sin-dominio"))).isEqualTo("otro");
        assertThat(MetaMediaUrls.domainForLog(null)).isEqualTo("otro");
    }
}
