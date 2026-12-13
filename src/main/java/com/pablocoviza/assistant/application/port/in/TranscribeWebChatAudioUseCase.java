package com.pablocoviza.assistant.application.port.in;

import com.pablocoviza.assistant.application.settings.WebChatAudioSettings;
import com.pablocoviza.assistant.domain.model.BusinessId;
import com.pablocoviza.assistant.domain.model.WebChatAudio;
import com.pablocoviza.assistant.domain.model.WebChatTranscript;
import java.util.Optional;

/** El micrófono de los chats de la web: pasa a texto un audio del visitante y se lo devuelve. No contesta. */
public interface TranscribeWebChatAudioUseCase {

    /** Los ajustes del audio de ese chat; vacío si el chat no existe, está apagado o no tiene el audio encendido. */
    Optional<WebChatAudioSettings> audio(BusinessId chat);

    /** Transcribe en el chat del audio, que tiene que tener el audio encendido. Nunca lanza por un fallo al transcribir. */
    WebChatTranscript transcribe(WebChatAudio audio);
}
