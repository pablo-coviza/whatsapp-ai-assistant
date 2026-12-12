package com.pablocoviza.assistant.application.service;

import com.pablocoviza.assistant.application.port.in.RecordMediaFailureUseCase;
import com.pablocoviza.assistant.application.port.out.AttentionTelemetry;
import com.pablocoviza.assistant.application.port.out.BusinessRepository;
import com.pablocoviza.assistant.application.settings.VoiceSettings;
import com.pablocoviza.assistant.application.telemetry.TelemetryEvent.MediaFailed;
import com.pablocoviza.assistant.domain.model.OrphanMediaFailure;

/**
 * Cuenta los 131052 que llegan sin id o sin remitente (docs/voz/03-diseno.md, 3.3): un evento con el negocio y el
 * código, sin contacto ni referencia. Con la voz apagada, o si el número no es de ningún negocio, no hace nada.
 */
public class MediaFailureService implements RecordMediaFailureUseCase {

    private final BusinessRepository businesses;
    private final VoiceSettings voice;
    private final AttentionTelemetry telemetry;

    public MediaFailureService(BusinessRepository businesses, VoiceSettings voice, AttentionTelemetry telemetry) {
        this.businesses = businesses;
        this.voice = voice;
        this.telemetry = telemetry;
    }

    @Override
    public void record(OrphanMediaFailure failure) {
        if (!voice.enabled()) {
            return;
        }
        businesses.findByPhoneNumberId(failure.phoneNumberId()).ifPresent(business ->
                telemetry.record(new MediaFailed(business.id(), OrphanMediaFailure.META_ERROR_CODE)));
    }
}
