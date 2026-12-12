package com.pablocoviza.assistant.driven.whatsapp;

import java.net.URI;
import java.util.List;
import java.util.Locale;

/**
 * A qué direcciones se puede mandar el token de un número para bajar un medio: solo https, en el puerto de siempre,
 * sin usuario en la dirección y en un dominio de Meta de la lista (ese dominio o uno que cuelgue de él). La
 * dirección la da Meta en cada descarga; si un día viniera otra cosa, el token no sale (docs/voz/03-diseno.md, 3.3).
 */
public final class MetaMediaUrls {

    private final List<String> hosts;

    public MetaMediaUrls(List<String> hosts) {
        this.hosts = hosts.stream().map(host -> host.toLowerCase(Locale.ROOT)).toList();
    }

    public boolean allowed(URI url) {
        if (url == null || !"https".equalsIgnoreCase(url.getScheme()) || url.getRawUserInfo() != null
                || url.getHost() == null || (url.getPort() != -1 && url.getPort() != 443)) {
            return false;
        }
        String host = url.getHost().toLowerCase(Locale.ROOT);
        return hosts.stream().anyMatch(allowed -> host.equals(allowed) || host.endsWith("." + allowed));
    }

    /** Para el log: las dos últimas partes del dominio («fbsbx.com»), o «otro». Nunca la dirección ni su ruta. */
    public static String domainForLog(URI url) {
        String host = url == null || url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        String[] labels = host.split("\\.");
        if (labels.length < 2) {
            return "otro";
        }
        String domain = labels[labels.length - 2] + "." + labels[labels.length - 1];
        return domain.matches("[a-z0-9-]{1,63}\\.[a-z]{2,24}") ? domain : "otro";
    }
}
