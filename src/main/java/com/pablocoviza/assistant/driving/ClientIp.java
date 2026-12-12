package com.pablocoviza.assistant.driving;

import jakarta.servlet.http.HttpServletRequest;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * La IP del visitante, para los topes por IP (el chat de la web, el enlace del panel). Nunca se guarda tal cual: quien
 * la usa la pasa por un seudónimo antes de contarla.
 */
public final class ClientIp {

    private static final Pattern IPV6_LITERAL = Pattern.compile("[0-9a-fA-F:.]{2,45}");

    private ClientIp() {
    }

    /**
     * En Cloud Run, Google añade la IP del cliente al final de X-Forwarded-For: lo de delante lo puede poner
     * cualquiera. Sin cabecera (en local), la del socket. Las IPv6 salen normalizadas a su /64 (normalize).
     */
    public static String of(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            String[] hops = forwarded.split(",");
            String last = hops[hops.length - 1].strip();
            if (!last.isEmpty()) {
                return normalize(last);
            }
        }
        return normalize(request.getRemoteAddr());
    }

    /**
     * Una conexión IPv6 suele tener un /64 entero (2^64 direcciones) y quien la tiene puede cambiar de dirección
     * dentro de él en cada petición: contar por dirección completa dejaría el tope por IP sin efecto. Una IPv6 se
     * cuenta por su /64 (los cuatro primeros grupos); una IPv4, y todo lo que no se lee como IPv6, tal cual.
     */
    public static String normalize(String address) {
        if (address == null || address.indexOf(':') < 0 || !IPV6_LITERAL.matcher(address).matches()) {
            return address;
        }
        try {
            // Con «:» dentro, la JDK lo lee como literal IPv6 y nunca pregunta al DNS.
            InetAddress parsed = InetAddress.getByName(address);
            if (!(parsed instanceof Inet6Address)) {
                return parsed.getHostAddress(); // ::ffff:a.b.c.d es una IPv4
            }
            byte[] bytes = parsed.getAddress();
            return "%x:%x:%x:%x::/64".formatted(group(bytes, 0), group(bytes, 2), group(bytes, 4), group(bytes, 6));
        } catch (UnknownHostException e) {
            return address;
        }
    }

    private static int group(byte[] bytes, int at) {
        return ((bytes[at] & 0xff) << 8) | (bytes[at + 1] & 0xff);
    }
}
