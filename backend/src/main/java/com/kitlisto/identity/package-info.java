/**
 * Identidad: login/logout/me/csrf, usuarios, Argon2id, rate limit de login y seguridad web (cadena de filtros,
 * sesion JDBC, CSRF, cabeceras, deny-by-default). Se mantiene en un solo modulo (en vez de separar
 * {@code security}) porque la cadena de filtros, el principal de sesion y el controlador de auth comparten tipos
 * y solo se exponen hacia afuera por HTTP; el resto de modulos no depende de identity.
 *
 * <p>Administracion de plataforma (6a, {@code identity.admin}): vive aca porque la sesion del admin, su segundo factor
 * y las cuentas que crea (usuarios e invitaciones) son de identidad. Opera en modo admin de plataforma de RLS
 * ({@link com.kitlisto.tenancy.PlatformTransactions}) y usa {@code providers} solo para el email de invitacion.
 * La moderacion de denuncias (6b) usa {@link com.kitlisto.messaging.ModerationQueries} dentro de esa transaccion: la
 * base limita al admin a las conversaciones denunciadas y al texto solo con la denuncia abierta. El reporte de comision
 * simulada (6c) usa {@link com.kitlisto.orders.CommissionQueries} del mismo modo.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Identity", allowedDependencies = {"tenancy", "audit", "shared", "providers", "messaging", "orders"})
package com.kitlisto.identity;
