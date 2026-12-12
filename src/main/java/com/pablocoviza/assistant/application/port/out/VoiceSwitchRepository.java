package com.pablocoviza.assistant.application.port.out;

import com.pablocoviza.assistant.domain.model.BusinessId;
import java.util.Optional;

/**
 * El interruptor de las notas de voz de cada negocio (docs/voz/03-diseno.md, 3.14): se enciende y se apaga sin
 * desplegar. Vale igual para un negocio y para una demo por contacto («demo-…»).
 */
public interface VoiceSwitchRepository {

    /**
     * Lo que dice el interruptor de ese negocio; vacío si no tiene ninguno (quien lo usa decide: apagado, o encendido
     * si la voz va para todos). Un interruptor que no es un sí claro es un no. Si el almacén no responde, lanza:
     * quien lo usa decide qué vale entonces.
     */
    Optional<Boolean> voiceEnabled(BusinessId business);
}
