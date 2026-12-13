/**
 * Catalogo minimo de la libreria (productos). Endpoints en {@code catalog.web}; casos de uso en
 * {@code catalog.product}, con {@code @TenantTransactional} (RLS) y auditoria atomica. Los productos no se borran:
 * se archivan (status ARCHIVED).
 */
@org.springframework.modulith.ApplicationModule(displayName = "Catalog", allowedDependencies = {"tenancy", "audit", "shared"})
package com.kitlisto.catalog;
