package com.pablocoviza.assistant.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MediaFailed;
import com.pablocoviza.assistant.domain.model.Business;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.OrphanMediaFailure;
import com.pablocoviza.assistant.driven.memory.ConfiguredBusinessRepository;
import com.pablocoviza.assistant.support.FakeTelemetry;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Un 131052 que llega sin id o sin remitente (docs/voz/03-diseno.md, 3.3): no hay a quién contestar, solo se cuenta,
 * con el negocio y el código. Con la voz apagada no cambia nada.
 */
class MediaFailureServiceTest {

    private static final Business NORA = new Business(new BusinessId("estudio-nora"), "Estudio Nora", "1234567890", "i",
            "f", "negocio@negocio.example", null, null, null, null, null, "100000000000999");

    private final FakeTelemetry telemetry = new FakeTelemetry();

    @Test
    void conLaVozEncendidaCuentaElMedioFallidoConElNegocioYElCodigo() {
        service(VoiceSettings.on()).record(new OrphanMediaFailure("1234567890"));

        assertThat(telemetry.events()).containsExactly((TelemetryEvent) new MediaFailed(NORA.id(), 131052));
    }

    @Test
    void conLaVozApagadaNoCambiaNada() {
        service(VoiceSettings.OFF).record(new OrphanMediaFailure("1234567890"));

        assertThat(telemetry.events()).isEmpty();
    }

    @Test
    void unNumeroQueNoEsDeNingunNegocioNoSeCuenta() {
        service(VoiceSettings.on()).record(new OrphanMediaFailure("999"));

        assertThat(telemetry.events()).isEmpty();
    }

    private MediaFailureService service(VoiceSettings voice) {
        return new MediaFailureService(new ConfiguredBusinessRepository(List.of(NORA)), voice, telemetry);
    }
}
