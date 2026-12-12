package com.pablocoviza.assistant.application.port.out;

import java.time.Instant;

/**
 * Meta puede reenviar el mismo webhook: cada wamid se procesa una sola vez.
 * Se guarda su referencia (Pseudonymizer.messageRef), nunca el wamid, que
 * lleva el teléfono codificado.
 * La retención se cuenta desde sentAt, el timestamp de Meta, y no desde la
 * hora de proceso: así cubre los reintentos de Meta (hasta 7 días desde el
 * envío) aunque el mensaje se atienda tarde.
 * También se registran los mensajes que envía el asistente (por su referencia),
 * para no confundirlos con los que el negocio manda a mano.
 */
public interface ProcessedMessageRepository {

    boolean registerIfNew(String messageRef, Instant sentAt);

    /**
     * Si esa referencia ya está registrada, sin registrarla. Sirve para saber si un
     * eco de la app es en realidad un mensaje que mandó el propio asistente.
     */
    boolean isRegistered(String messageRef);
}
