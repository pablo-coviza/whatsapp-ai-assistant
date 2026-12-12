package com.pablocoviza.assistant.application.settings;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * El panel del negocio (docs/panel-negocio.md). host: si no está vacío, la página solo contesta a ese host y el
 * enlace del correo va a él; vacío mientras no haya dominio (entonces, el host de la petición: en Cloud Run es el de
 * run.app, porque Cloud Run encamina por él). publicUrl: la dirección pública del panel en este entorno
 * («https://pablocoviza.com/panel», que redirige a la de run.app), la que va en los correos al negocio: en el del
 * enlace mágico, con el token detrás de «#», y en los avisos, sin él; null si el entorno no tiene (entonces el enlace
 * va al host de arriba y los avisos no nombran el panel). Decidido por Pablo el 20/11/2026, cuando el correo del
 * enlace, con una dirección de run.app, cayó en spam.
 */
public record PanelSettings(String host, String publicUrl) {

    private static final String DOMAIN = "[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+";
    private static final Pattern HOST = Pattern.compile(DOMAIN);
    /** Un dominio y una ruta sencilla: sin puerto, sin «?» y sin «#», que es donde va el token del enlace. */
    private static final Pattern PUBLIC_URL = Pattern.compile("https://" + DOMAIN + "(/[a-z0-9._~-]+)*");

    public PanelSettings {
        host = host == null || host.isBlank() ? null : host.strip().toLowerCase(Locale.ROOT);
        if (host != null && !HOST.matcher(host).matches()) {
            throw new IllegalArgumentException("El host del panel es un dominio, sin esquema ni ruta");
        }
        publicUrl = publicUrl == null || publicUrl.isBlank() ? null : publicUrl.strip();
        if (publicUrl != null && !PUBLIC_URL.matcher(publicUrl).matches()) {
            throw new IllegalArgumentException("La dirección pública del panel es «https://dominio/ruta», en minúsculas,"
                    + " sin barra final, puerto, «?» ni «#»");
        }
    }

    public PanelSettings(String host) {
        this(host, null);
    }

    /** Si un host de petición tiene forma de dominio (para el enlace del correo cuando no hay host fijo). */
    public static boolean validHost(String host) {
        return host != null && HOST.matcher(host).matches();
    }

    /** La dirección pública tal como se escribe en un aviso («pablocoviza.com/panel»); null si no hay. */
    public String publicAddress() {
        return publicUrl == null ? null : publicUrl.substring("https://".length());
    }
}
