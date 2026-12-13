package com.kitlisto.audit;

/** Pseudonimizacion de identificadores para auditoria (HMAC-SHA256 con clave del servidor). */
public interface AuditPseudonymizer {

    /** HMAC-SHA256 en hexadecimal del valor ya normalizado (p. ej. email en minusculas). */
    String hmac(String normalizedValue);
}
