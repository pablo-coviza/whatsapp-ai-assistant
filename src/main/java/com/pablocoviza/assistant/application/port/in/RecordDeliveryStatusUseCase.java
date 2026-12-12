package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.DeliveryStatus;

/** Registra un aviso de estado de Meta (enviado, entregado, leído, fallido) como evento whatsapp_estado. */
public interface RecordDeliveryStatusUseCase {

    void record(DeliveryStatus status);
}
