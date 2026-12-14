/**
 * Sucursales de una libreria: nombre, direccion, ciudad, provincia y notas de retiro. Las ofertas de la Fase 4 las
 * referencian para indicar donde se retira el kit. Endpoints en {@code stores.web}: lectura para OWNER y STAFF,
 * escritura solo para OWNER. Las sucursales no se borran: se archivan.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Stores", allowedDependencies = {"tenancy", "audit", "shared"})
package com.kitlisto.stores;
