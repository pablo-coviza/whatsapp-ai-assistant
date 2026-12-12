package com.pablocoviza.assistant.driving.internal;

import com.pablocoviza.assistant.application.service.booking.ReminderService;
import java.util.Map;
import org.springframework.context.annotation.Conditional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /internal/tick: lo llama Cloud Scheduler a las 18:00, 19:00 y 20:00 de Madrid, la franja de los recordatorios
 * (docs/recordatorios.md). Sin un token válido de la cuenta del planificador, 401 sin hacer nada. La respuesta
 * solo lleva cuántos recordatorios salieron y cuántos envíos fallaron.
 */
@RestController
@Conditional(TickEnabled.class)
public class TickController {

    private static final String BEARER = "Bearer ";

    private final TickAuthenticator authenticator;
    private final ReminderService reminders;

    public TickController(TickAuthenticator authenticator, ReminderService reminders) {
        this.authenticator = authenticator;
        this.reminders = reminders;
    }

    @PostMapping("/internal/tick")
    public ResponseEntity<Map<String, Integer>> tick(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization) {
        String token = authorization != null && authorization.startsWith(BEARER) ? authorization.substring(BEARER.length()) : null;
        if (!authenticator.allows(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ReminderService.Result result = reminders.tick();
        return ResponseEntity.ok(Map.of("enviados", result.sent(), "errores", result.failed()));
    }
}
