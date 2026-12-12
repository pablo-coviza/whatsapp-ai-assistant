package com.pablocoviza.assistant.application.settings;

import java.time.Duration;
import java.util.List;

/**
 * La descarga de un audio de WhatsApp (docs/voz/03-diseno.md, 3.3). maxBytes: el tope de lo que se baja; una nota
 * de 1 minuto pesa unos 200 KB. connectTimeout y readTimeout: lo que se espera a conectar y a cada respuesta.
 * hosts: los dominios de Meta de los que se acepta la dirección de descarga (ese dominio o uno que cuelgue de él);
 * a cualquier otro no se le manda el token.
 */
public record MediaDownloadSettings(int maxBytes, Duration connectTimeout, Duration readTimeout, List<String> hosts) {

    public static final MediaDownloadSettings DEFAULT = new MediaDownloadSettings(1024 * 1024, Duration.ofSeconds(3),
            Duration.ofSeconds(5), List.of("lookaside.fbsbx.com"));

    public MediaDownloadSettings {
        hosts = hosts == null ? List.of() : hosts.stream().map(host -> host.strip().toLowerCase(java.util.Locale.ROOT)).toList();
        if (maxBytes <= 0 || connectTimeout == null || !connectTimeout.isPositive() || readTimeout == null
                || !readTimeout.isPositive() || hosts.isEmpty()
                || hosts.stream().anyMatch(host -> !host.matches("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+"))) {
            throw new IllegalArgumentException("Ajustes de la descarga de medios no válidos");
        }
    }
}
