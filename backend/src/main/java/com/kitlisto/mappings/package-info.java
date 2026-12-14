/**
 * Equivalencias (Product Mapping): para cada articulo de una version publicada de lista escolar, la libreria elige un
 * producto principal de su catalogo y hasta 5 sustitutos ordenados. Son datos de la libreria (RLS por tenant): la
 * institucion y las demas librerias no los ven. Solo se escriben sobre la version vigente; las reemplazadas quedan de
 * solo lectura. Base de los kits de la Fase 4 (cantidades y precio se definen alli).
 */
@org.springframework.modulith.ApplicationModule(displayName = "Mappings",
        allowedDependencies = {"tenancy", "audit", "shared", "catalog", "schoollists"})
package com.kitlisto.mappings;
