/**
 * Tenancy: tenant = libreria o institucion ({@link TenantKind}), membresia usuario-tenant, contexto de tenant por solicitud y puente hacia RLS de
 * PostgreSQL. La API es el paquete base; {@code tenancy.internal} es interno. No depende de otros modulos.
 *
 * <p>Puente RLS (decision de diseno): los casos de uso de tenant se anotan con {@link TenantTransactional}
 * (reemplaza a {@code @Transactional}). Un advisor de Spring AOP abre la transaccion el mismo, y como PRIMERA
 * sentencia ejecuta {@code set_config('app.tenant_id'|'app.user_id', ..., true)} en esa conexion. Sin
 * {@link TenantContext} lanza IllegalStateException antes de tocar la base. No depende del orden relativo con
 * el interceptor de {@code @Transactional} porque el advisor ES el limite transaccional.
 *
 * <p>Semantica REQUIRED: si ya hay una transaccion activa el caso de uso se une a ella. Entonces se VERIFICA (no
 * se reemplaza) el contexto: una transaccion ya fijada a otro tenant o usuario provoca IllegalStateException;
 * una transaccion sin contexto se fija. Una transaccion nunca cambia de tenant a mitad de camino.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Tenancy", allowedDependencies = {})
package com.kitlisto.tenancy;
