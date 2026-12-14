/**
 * Listas escolares versionadas. Identidad: institucion + ciclo + grado + division opcional (school_list). Contenido:
 * versiones (school_list_version) con items. Como maximo un borrador y una version vigente por lista; publicar una
 * nueva version deja la anterior como SUPERSEDED (inmutable, la base lo impone con triggers) para que las ofertas que
 * la referencian no cambien.
 *
 * <p>Publicar exige institucion VERIFIED (decision de producto 2026-12-13). Las librerias leen solo versiones
 * vigentes de listas activas de instituciones verificadas ({@link PublishedListService}).
 *
 * <p>Las proyecciones de lectura unen por SQL con academic_year, grade y tenant (solo lectura, mismo esquema); las
 * referencias de escritura se validan con la API de {@code academics}.
 */
@org.springframework.modulith.ApplicationModule(displayName = "School lists",
        allowedDependencies = {"tenancy", "audit", "shared", "academics"})
package com.kitlisto.schoollists;
