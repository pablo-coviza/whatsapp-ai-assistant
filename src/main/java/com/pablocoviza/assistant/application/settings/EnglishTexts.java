package com.pablocoviza.assistant.application.settings;

import com.pablocoviza.assistant.domain.model.HandoffReason;

/**
 * Los textos fijos de WhatsApp en inglés (12/12/2026): los mismos que en castellano llevan ReplySettings, VoiceSettings
 * y DemoSettings, para el cliente que escribe en inglés (ReplyLanguage). Dicen lo mismo y prometen lo mismo que los
 * castellanos; {negocio} se cambia por el nombre del negocio y {cuando}, por antes de qué hora le escribe una persona
 * (HandoffReplies). La palabra del aviso de IA es PERSON, que vale igual que PERSONA (HandoffDetector).
 *
 * <p>fallback: lo que en castellano es la respuesta fija de la ficha de cada negocio (business.fallbackReply), cuando la
 * IA no contesta o el presupuesto está cortado; en inglés es uno para todos, porque las fichas no la traen. Las citas
 * no están aquí: la cita solo se entiende escrita en castellano. demoGreeting no invita a pedir cita por eso mismo.
 */
public record EnglishTexts(
        String aiNotice,
        String unsupportedType,
        String delayApology,
        String handoff,
        String handoffComplaint,
        String handoffHealth,
        String handoffHealthNoApp,
        String unknown,
        String agendaDown,
        String fallback,
        String mediaFailed,
        String audioFailed,
        String audioTooLong,
        String audioTooLongDemo,
        String audioUnclear,
        String audioCap,
        String audioUnavailable,
        String audioUnsubscribe,
        String demoGreeting,
        String demoUnknown,
        String demoHandoff,
        String demoHandoffComplaint,
        String demoHandoffHealth) {

    public static final EnglishTexts DEFAULT = new EnglishTexts(
            "Hi, I'm the AI virtual assistant of {negocio}. If you'd rather talk to a person, type PERSON.",
            "I can only read written messages. Could you type it? I'll answer right away.",
            "Sorry for the wait. Your message got stuck on our side for a while.",
            "OK. I'm passing your message to {negocio} so a person can answer you.{cuando} Until then I won't reply"
                    + " here.",
            "I'm sorry that happened. I'm passing your message to {negocio} so a person can look into it and answer"
                    + " you.{cuando} Until then I won't reply here.",
            "It's better that a person from {negocio} answers this, not me.{cuando} Until then I won't reply here.",
            "It's better to talk about this with a person from {negocio}, in person or by phone. For anything else,"
                    + " I'm still here.",
            "I'm not sure about this and I'd rather not make it up. I'm passing it to {negocio} so a person can answer"
                    + " you here.",
            "I can't check the calendar of {negocio} right now. Try again in a few minutes or, if it's urgent, type"
                    + " PERSON and someone from the business will answer you.",
            "I can't answer you properly right now, and I'd rather not get it wrong. Type PERSON and someone from"
                    + " {negocio} will answer you here as soon as they can.",
            "I couldn't open what you sent. Could you send it again or type it?",
            "I couldn't listen to your voice note. Could you send it again or type it?",
            "Your voice note is long and I can't listen to all of it. Could you send one under a minute or type it?",
            "Your voice note is long and I can't listen to all of it. Could you send one under 30 seconds or type it?",
            "I'm not sure I understood you correctly. Could you type it?",
            "I can't listen to any more voice notes today. Type it and I'll answer.",
            "I can't listen to voice notes right now. Could you type it? I'll answer right away.",
            "To stop the reminders, type BAJA.",
            "This is a demo of your assistant: ask me what your customers ask you.",
            "I'm not sure about this and I'd rather not make it up. In the real assistant, this question would reach"
                    + " you by email and I'd stay quiet in this chat until you answered. Since this is a demo, I'm still"
                    + " here: ask me something else.",
            "In the real assistant, I'd notify you by email here and stay quiet in this chat until you answered. Since"
                    + " this is a demo, I'm still here: ask me anything.",
            "I'm sorry that happened. In the real assistant, I'd notify you by email here so a person could look into"
                    + " it, and I'd stay quiet in this chat. Since this is a demo, I'm still here.",
            "It's better that a person answers this, not me. In the real assistant, I'd notify you by email here and"
                    + " stay quiet in this chat. Since this is a demo, I'm still here: ask me something else.");

    /** Lo que se contesta a quien pasa al negocio por ese motivo, con {negocio} y {cuando} sin cambiar. */
    public String handoff(HandoffReason reason) {
        return switch (reason) {
            case QUEJA -> handoffComplaint;
            case SALUD -> handoffHealth;
            case PERSONA, INSULTO -> handoff;
        };
    }

    /** Lo que una demo contesta a quien, en un negocio de verdad, pasaría al negocio por ese motivo. */
    public String demoHandoff(HandoffReason reason) {
        return switch (reason) {
            case QUEJA -> demoHandoffComplaint;
            case SALUD -> demoHandoffHealth;
            case PERSONA, INSULTO -> demoHandoff;
        };
    }
}
