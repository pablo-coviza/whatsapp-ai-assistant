package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.BusinessToken;
import java.time.Instant;
import java.util.Objects;

/**
 * Dónde se guarda lo que da de sí el alta de un negocio: su token, el id de su cuenta de WhatsApp (WABA) y de su
 * número, su país y el PIN con el que se registró el número. Es un secreto: en producción, una versión nueva del
 * secreto «altas» de Secret Manager, que lee infra/scripts/alta-negocio-prd.sh para cerrar el alta. Nunca se
 * registra en logs.
 */
public interface SignupStore {

    /** Guarda el alta y devuelve el nombre de la versión guardada (sin nada secreto). */
    String save(SignupRecord record);

    /**
     * registered: si el número está registrado en la Cloud API: con el PIN de este alta o, si viene de la app
     * WhatsApp Business (onBusinessApp, coexistencia), ya de antes y sin PIN, porque la guía de Meta dice que ese
     * paso se salta. Si no, registerErrorCode dice por qué (el código de Meta, del registro o de no haber podido
     * saber si viene de la app) y el registro se repite a mano (infra/scripts/registrar-numero-prd.sh), nunca con un
     * número de la app. Solo hay PIN cuando se intentó el registro en este alta.
     */
    record SignupRecord(
            BusinessId business,
            String country,
            String wabaId,
            String phoneNumberId,
            BusinessToken token,
            String pin,
            boolean registered,
            Integer registerErrorCode,
            boolean onBusinessApp,
            Instant at) {

        public SignupRecord {
            Objects.requireNonNull(business, "business");
            Objects.requireNonNull(country, "country");
            Objects.requireNonNull(wabaId, "wabaId");
            Objects.requireNonNull(phoneNumberId, "phoneNumberId");
            Objects.requireNonNull(token, "token");
            Objects.requireNonNull(at, "at");
            if (registered && !onBusinessApp && pin == null) {
                throw new IllegalArgumentException("un número registrado en este alta lleva su PIN");
            }
        }

        /** Sin el token ni el PIN. */
        @Override
        public String toString() {
            return "SignupRecord[" + business.value() + ", " + country + ", waba " + wabaId + ", número " + phoneNumberId
                    + ", registrado " + registered + (onBusinessApp ? ", de la app WhatsApp Business" : "") + "]";
        }
    }
}
