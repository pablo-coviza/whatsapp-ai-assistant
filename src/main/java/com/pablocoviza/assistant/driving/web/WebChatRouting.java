package com.pablocoviza.assistant.driving.web;

/**
 * defaultChat: el id del chat que contesta en POST /web/chat, sin id (assistant.default-web-chat); null si
 * ninguno.
 */
public record WebChatRouting(String defaultChat) {
}
