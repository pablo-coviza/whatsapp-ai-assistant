package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.domain.model.AttentionResult;
import com.pablocoviza.assistant.domain.model.IncomingMessage;

public interface AttendMessageUseCase {

    AttentionResult attend(IncomingMessage message);
}
