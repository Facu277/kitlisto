/**
 * Datos sinteticos de demostracion (solo perfiles local y demo). Excepcion consciente a los limites de modulo:
 * es una herramienta de carga que escribe directamente en las tablas de identity/tenancy/catalog (con RLS aplicado
 * mediante {@code RlsSession}) para no ampliar la API de esos modulos con operaciones de alta que 1b no expone.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Demo", allowedDependencies = {"tenancy", "shared"})
package com.kitlisto.demo;
