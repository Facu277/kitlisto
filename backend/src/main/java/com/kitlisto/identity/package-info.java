/**
 * Identidad: login/logout/me/csrf, usuarios, Argon2id, rate limit de login y seguridad web (cadena de filtros,
 * sesion JDBC, CSRF, cabeceras, deny-by-default). Se mantiene en un solo modulo (en vez de separar
 * {@code security}) porque la cadena de filtros, el principal de sesion y el controlador de auth comparten tipos
 * y solo se exponen hacia afuera por HTTP; el resto de modulos no depende de identity.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Identity", allowedDependencies = {"tenancy", "audit", "shared"})
package com.kitlisto.identity;
