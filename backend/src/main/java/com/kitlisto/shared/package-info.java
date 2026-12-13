/**
 * Nucleo compartido (shared kernel) minimo: excepciones de dominio con traduccion a HTTP, formato Problem Details
 * con codigos estables, identificador de solicitud, origen de datos, pagina de resultados, validacion de texto y
 * utilidades de enmascaramiento para logs. No contiene logica de negocio ni depende de otros modulos.
 * La API es el paquete base; {@code shared.web} es interno.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Shared", allowedDependencies = {})
package com.kitlisto.shared;
