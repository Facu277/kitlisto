package com.kitlisto.identity.auth;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.util.regex.Pattern;

/**
 * Datos del cliente para rate limit y auditoria. La IP es {@code remoteAddr}: en 1b se ignora X-Forwarded-For
 * (sin proxy confiable configurado). En auditoria solo se guarda la IP truncada (/24 IPv4, /48 IPv6).
 */
public record ClientInfo(String rateLimitKey, String truncatedIp, String userAgent) {

    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    static final int MAX_USER_AGENT = 200;

    public static ClientInfo from(HttpServletRequest request) {
        return new ClientInfo(rateLimitKey(request.getRemoteAddr()), truncate(request.getRemoteAddr()),
                cleanUserAgent(request.getHeader("User-Agent")));
    }

    static String cleanUserAgent(String raw) {
        if (raw == null) {
            return "";
        }
        String clean = CONTROL.matcher(raw).replaceAll("");
        return clean.length() > MAX_USER_AGENT ? clean.substring(0, MAX_USER_AGENT) : clean;
    }

    /** IPv4 a.b.c.0/24; IPv6 primeros 48 bits. Entrada no literal: "unknown" (sin resolver DNS). */
    static String truncate(String ip) {
        try {
            byte[] raw = InetAddress.ofLiteral(ip).getAddress();
            if (raw.length == 4) {
                return (raw[0] & 0xff) + "." + (raw[1] & 0xff) + "." + (raw[2] & 0xff) + ".0/24";
            }
            return String.format("%x:%x:%x::/48", ((raw[0] & 0xff) << 8) | (raw[1] & 0xff),
                    ((raw[2] & 0xff) << 8) | (raw[3] & 0xff), ((raw[4] & 0xff) << 8) | (raw[5] & 0xff));
        } catch (RuntimeException notLiteral) {
            return "unknown";
        }
    }

    /** Clave de rate limit: IPv4 completa; IPv6 por prefijo /64 (evita rotar dentro de una misma red). */
    static String rateLimitKey(String ip) {
        try {
            byte[] raw = InetAddress.ofLiteral(ip).getAddress();
            if (raw.length == 4) {
                return (raw[0] & 0xff) + "." + (raw[1] & 0xff) + "." + (raw[2] & 0xff) + "." + (raw[3] & 0xff);
            }
            StringBuilder key = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                key.append(String.format("%02x", raw[i]));
            }
            return key + "::/64";
        } catch (RuntimeException notLiteral) {
            return "unknown";
        }
    }
}
