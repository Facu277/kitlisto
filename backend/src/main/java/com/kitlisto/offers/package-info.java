/**
 * Ofertas de librerias (Kit Builder + oferta comercial). Una oferta contiene su kit (una linea por articulo de la
 * lista, con un producto propio elegido entre las equivalencias) y sus datos comerciales: precio final, vigencia,
 * sucursales de retiro y formas de cobro. Queda atada a una version especifica de la lista. Datos de la libreria
 * (RLS por tenant). En 4a solo borradores; publicar, pausar, archivar y stock llegan en 4b.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Offers",
        allowedDependencies = {"tenancy", "audit", "shared", "catalog", "schoollists", "mappings", "stores"})
package com.kitlisto.offers;
