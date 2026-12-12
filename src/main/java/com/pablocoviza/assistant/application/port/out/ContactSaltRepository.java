package com.pablocoviza.assistant.application.port.out;

/**
 * Sal de cada contacto, guardada por su id de búsqueda (HMAC del teléfono,
 * nunca el teléfono). Borrar la sal desvincula todos los seudónimos de esa
 * persona.
 */
public interface ContactSaltRepository {

    /** La sal de ese contacto; si no tiene, crea newSalt. Con concurrencia, todos reciben la misma. */
    byte[] saltFor(String lookupId, byte[] newSalt);
}
