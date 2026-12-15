package com.kitlisto.shared;

import java.time.ZoneId;

/**
 * Zona horaria del negocio (6e): define "hoy" para vigencias, vencimientos, filtros por fecha y el mes de los
 * reportes. Única para todo el backend (antes había Jujuy y Buenos Aires: mismo horario, pero dos fuentes).
 */
public final class BusinessTime {

    public static final ZoneId ZONE = ZoneId.of("America/Argentina/Buenos_Aires");

    private BusinessTime() {
    }
}
