package com.pablocoviza.assistant.application.settings;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * El alta de un negocio con Embedded Signup (docs/arquitectura.md, 3.4). appId y configId: la app de Meta y su
 * configuración de Embedded Signup (no son secretos: van en la página). graphVersion: la de la Graph API
 * («v26.0»), para el SDK de Facebook. host: si no está vacío, la página solo contesta a ese host («alta.<dominio>»);
 * vacío mientras Pablo no decida el dominio (docs/pendientes.md).
 */
public record SignupSettings(String appId, String configId, String graphVersion, String host) {

    private static final Pattern ID = Pattern.compile("[0-9]{6,20}");
    private static final Pattern VERSION = Pattern.compile("v[0-9]{1,3}\\.[0-9]");
    private static final Pattern HOST = Pattern.compile("[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+");

    public SignupSettings {
        Objects.requireNonNull(appId, "appId");
        Objects.requireNonNull(configId, "configId");
        Objects.requireNonNull(graphVersion, "graphVersion");
        if (!ID.matcher(appId).matches() || !ID.matcher(configId).matches()) {
            throw new IllegalArgumentException("El id de la app de Meta y el de la configuración de Embedded Signup son solo cifras");
        }
        if (!VERSION.matcher(graphVersion).matches()) {
            throw new IllegalArgumentException("La versión de la Graph API tiene la forma vNN.0");
        }
        host = host == null || host.isBlank() ? null : host.strip().toLowerCase(java.util.Locale.ROOT);
        if (host != null && !HOST.matcher(host).matches()) {
            throw new IllegalArgumentException("El host de la página de alta es un dominio, sin esquema ni ruta");
        }
    }
}
