package com.pablocoviza.assistant.driven.email;

import org.springframework.web.util.HtmlUtils;

/** Cuerpo HTML sencillo a partir del texto: un párrafo por cada línea en blanco, y el pie, escapados. */
public final class EmailBodies {

    public static final String FOOTER = "Es un aviso automático del asistente de WhatsApp. No hace falta contestar a este correo.";

    private EmailBodies() {
    }

    public static String text(String body) {
        return body + "\n\n" + FOOTER;
    }

    public static String html(String body) {
        return "<!doctype html><html lang=\"es\"><body style=\"font-family:sans-serif;font-size:16px;line-height:1.5\">"
                + paragraphs(body)
                + "<p style=\"color:#666;font-size:13px\">" + HtmlUtils.htmlEscape(FOOTER) + "</p>"
                + "</body></html>";
    }

    private static String paragraphs(String body) {
        StringBuilder html = new StringBuilder();
        for (String paragraph : body.split("\n\s*\n")) {
            html.append("<p>").append(HtmlUtils.htmlEscape(paragraph.strip()).replace("\n", "<br>")).append("</p>");
        }
        return html.toString();
    }
}
