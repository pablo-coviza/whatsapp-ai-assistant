package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.application.settings.WebChatSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.WebChatQuestion;
import com.pablocoviza.assistant.domain.model.WebChatReply;
import java.util.Optional;

public interface AnswerWebChatUseCase {

    /** El chat encendido con ese id; vacío si no existe o está apagado. */
    Optional<WebChatSettings> chat(BusinessId id);

    /** Contesta en el chat de la pregunta, que tiene que estar encendido. */
    WebChatReply answer(WebChatQuestion question);
}
