package com.pablocoviza.assistant.driving.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

/** La IP que se cuenta para el tope por IP del chat de la web (sin arrancar Spring). */
class WebChatControllerTest {

    @Test
    void dosDireccionesDelMismoSesentaYCuatroDanLaMismaIp() {
        String first = WebChatController.normalizeIp("2001:db8:aaaa:bbbb:1111:2222:3333:4444");
        String second = WebChatController.normalizeIp("2001:db8:aaaa:bbbb:ffff:eeee:dddd:cccc");
        String compressed = WebChatController.normalizeIp("2001:0DB8:aaaa:bbbb::1");

        assertThat(second).isEqualTo(first);
        assertThat(compressed).isEqualTo(first);
        assertThat(first).isEqualTo("2001:db8:aaaa:bbbb::/64");
    }

    @Test
    void dosSesentaYCuatroDistintosSiguenSiendoDistintos() {
        assertThat(WebChatController.normalizeIp("2001:db8:aaaa:bbbb::1"))
                .isNotEqualTo(WebChatController.normalizeIp("2001:db8:aaaa:bbbc::1"));
    }

    @Test
    void unaIpv4SeQuedaTalCual() {
        assertThat(WebChatController.normalizeIp("203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    void unaIpv4DentroDeIpv6SeCuentaComoIpv4() {
        assertThat(WebChatController.normalizeIp("::ffff:203.0.113.7")).isEqualTo("203.0.113.7");
    }

    @Test
    void loQueNoSeLeeComoIpSeQuedaTalCualYSinPreguntarAlDns() {
        for (String odd : new String[] {"unknown", "203.0.113.57.ab12", "fe80::1%eth0", "no:es:una:ip:zzzz", "::::::::::"}) {
            assertThat(WebChatController.normalizeIp(odd)).as(odd).isEqualTo(odd);
        }
    }

    @Test
    void clientIpNormalizaElUltimoSaltoDeXForwardedForYElSocket() {
        MockHttpServletRequest forwarded = new MockHttpServletRequest();
        forwarded.addHeader("X-Forwarded-For", "198.51.100.200, 2001:db8:1:2:aaaa:bbbb:cccc:dddd");
        MockHttpServletRequest sameBlock = new MockHttpServletRequest();
        sameBlock.addHeader("X-Forwarded-For", "2001:db8:1:2:1:2:3:4");
        MockHttpServletRequest socket = new MockHttpServletRequest();
        socket.setRemoteAddr("2001:db8:1:2:9:9:9:9");
        MockHttpServletRequest v4 = new MockHttpServletRequest();
        v4.addHeader("X-Forwarded-For", "203.0.113.7");

        assertThat(WebChatController.clientIp(forwarded)).isEqualTo("2001:db8:1:2::/64");
        assertThat(WebChatController.clientIp(sameBlock)).isEqualTo(WebChatController.clientIp(forwarded));
        assertThat(WebChatController.clientIp(socket)).isEqualTo(WebChatController.clientIp(forwarded));
        assertThat(WebChatController.clientIp(v4)).isEqualTo("203.0.113.7");
    }
}
