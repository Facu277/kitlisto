/**
 * Portal publico (Fase 4c): instituciones, listas vigentes y ofertas publicadas, sin login. Es un modelo de SOLO
 * LECTURA que consulta con SQL las tablas de schoollists, offers y stores en modo marketplace
 * ({@link com.kitlisto.tenancy.MarketplaceTransactional}): RLS solo deja ver lo publicado de tenants verificados y
 * la consulta aplica la visibilidad completa (version vigente, vigencia, sucursal activa). Nunca expone ids de
 * tenant, stock exacto, ids de producto ni datos de auditoria. Excepcion documentada a "cada modulo lee sus tablas".
 */
@org.springframework.modulith.ApplicationModule(displayName = "Marketplace",
        allowedDependencies = {"tenancy", "shared"})
package com.kitlisto.marketplace;
