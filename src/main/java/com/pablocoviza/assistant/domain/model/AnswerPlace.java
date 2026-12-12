package com.pablocoviza.assistant.domain.model;

/**
 * Dónde puede contestar un negocio al cliente que el asistente le ha pasado, para que el aviso le mande al sitio
 * bueno (visto el 20/11/2026: el aviso mandaba a WhatsApp a un negocio sin app). whatsappApp: el negocio tiene su
 * número en la app WhatsApp Business (coexistencia) y ve ahí el chat. panel: la dirección de su panel tal como se
 * escribe en el correo («pablocoviza.com/panel»), sin enlace mágico; null si este entorno no la tiene. Sin panel, el
 * aviso dice lo de siempre («Entra en WhatsApp»): no hay otro sitio al que mandarle.
 */
public record AnswerPlace(boolean whatsappApp, String panel) {

    /** No se sabe nada del negocio ni hay panel: el aviso de siempre. */
    public static final AnswerPlace UNKNOWN = new AnswerPlace(false, null);

    public AnswerPlace {
        panel = panel == null || panel.isBlank() ? null : panel.strip();
    }

    public boolean hasPanel() {
        return panel != null;
    }
}
