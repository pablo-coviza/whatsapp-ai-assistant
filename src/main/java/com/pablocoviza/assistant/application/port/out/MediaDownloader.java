package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.MediaRef;
import java.time.Instant;

/**
 * Baja de WhatsApp el audio que mandó un cliente, a memoria y nada más (docs/voz/03-diseno.md, 3.3 y 3.5). Nunca
 * lanza: lo que falle vuelve como resultado, para que el cliente reciba siempre una respuesta. Ni el audio, ni su
 * dirección, ni el id del medio, ni el token salen de aquí a un log.
 */
public interface MediaDownloader {

    /** deadline: la hora a la que se acaba el plazo de toda la etapa; la descarga no la pasa. */
    Result download(Business business, MediaRef media, Instant deadline);

    sealed interface Result {

        /** El audio entero, en memoria. Quien lo recibe lo suelta al acabar. */
        record Downloaded(byte[] bytes) implements Result {

            /** Los bytes no se imprimen. */
            @Override
            public String toString() {
                return "Downloaded[" + bytes.length + " bytes]";
            }
        }

        /** Pesa más del tope: no se baja, o se deja de bajar al pasarlo. Casi siempre es un audio largo. */
        record TooLarge() implements Result {
        }

        record Failed(Failure failure) implements Result {
        }
    }

    /**
     * SIN_URL: Meta no dio la dirección del medio (o no hay token para ese número). DESCARGA: la dirección no dio
     * el audio. URL_NO_ADMITIDA: la dirección no es https o no es de un dominio de Meta, y el token no se manda.
     * SIN_PLAZO: se acabó el plazo de la etapa.
     */
    enum Failure { SIN_URL, DESCARGA, URL_NO_ADMITIDA, SIN_PLAZO }
}
