package com.pablocoviza.assistant.driving.whatsapp;

import com.pablocoviza.assistant.driving.whatsapp.dto.WebhookPayload;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lee el cuerpo del webhook con límites estrictos: un webhook de Meta tiene
 * unos 7 niveles de anidamiento y textos de como mucho 4.096 caracteres, así
 * que lo que se pase es basura o un ataque, aunque venga firmado.
 */
public class WebhookPayloadReader {

    static final int MAX_NESTING_DEPTH = 32;
    static final int MAX_STRING_LENGTH = 64 * 1024;

    private final JsonMapper jsonMapper = JsonMapper.builder(JsonFactory.builder()
                    .streamReadConstraints(StreamReadConstraints.builder()
                            .maxNestingDepth(MAX_NESTING_DEPTH)
                            .maxStringLength(MAX_STRING_LENGTH)
                            .build())
                    .build())
            .build();

    public WebhookPayload read(byte[] body) throws JacksonException {
        return jsonMapper.readValue(body, WebhookPayload.class);
    }
}
