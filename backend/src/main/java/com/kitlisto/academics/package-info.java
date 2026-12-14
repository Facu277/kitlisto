/**
 * Estructura academica de una institucion: ciclos lectivos y salas/grados por nivel (Inicial, Primario).
 * La API publica (paquete base) la usa tambien {@code schoollists} para validar referencias dentro del mismo tenant.
 * Endpoints en {@code academics.web}, solo para INSTITUTION_ADMIN.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Academics", allowedDependencies = {"tenancy", "audit", "shared"})
package com.kitlisto.academics;
