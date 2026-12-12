package com.pablocoviza.assistant.driving.panel;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * La página del panel no manda a WhatsApp a un negocio sin app (21/11/2026): una consulta de más de 24 horas, o cuya
 * pregunta ya no está en la memoria, decía «contéstale desde tu WhatsApp» y «míralo en tu WhatsApp» a todos. Ahora lo
 * dice solo con whatsapp_app en el resumen. Que se ve así en un navegador se comprobó con Chromium
 * (docs/panel-negocio.md, sección 14); aquí se vigila que los dos textos siguen en la página y que cada «tu WhatsApp»
 * va detrás de la comprobación de la app.
 */
class PanelPageAnswerPlaceTest {

    private static String page() throws IOException {
        return new ClassPathResource("panel/panel.html").getContentAsString(StandardCharsets.UTF_8);
    }

    @Test
    void laPaginaMiraSiElNegocioTieneApp() throws IOException {
        assertThat(page()).contains("var app = !!(resumen && resumen.whatsapp_app);");
    }

    @Test
    void sinAppLosTextosNoMandanAWhatsApp() throws IOException {
        assertThat(page()).contains("' · han pasado más de 24 h: WhatsApp ya no deja escribirle'",
                "'Lo que preguntó ya no está en la memoria de 24 horas.'");
    }

    /** Cada vez que la página nombra «tu WhatsApp», va en la rama de un negocio con app. */
    @Test
    void cadaTuWhatsAppVaDetrasDeLaComprobacionDeLaApp() throws IOException {
        Matcher matcher = Pattern.compile("tu WhatsApp").matcher(page());
        int found = 0;
        while (matcher.find()) {
            found++;
            String before = page().substring(Math.max(0, matcher.start() - 160), matcher.start());
            assertThat(before).as("«tu WhatsApp» número " + found).contains("app ?");
        }
        assertThat(found).isEqualTo(2);
    }
}
