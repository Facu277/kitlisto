/**
 * Puertos hacia servicios externos (pagos, email, WhatsApp, archivos, suscripciones) y reloj.
 *
 * <p>El paquete base es la API pública del módulo: solo interfaces y tipos de valor.
 * Las implementaciones viven en subpaquetes internos. En el MVP solo existen implementaciones
 * fake ({@link com.kitlisto.providers.FakeProvider}); {@code safety.ProviderSafetyGuard} impide
 * arrancar si detecta un proveedor real o credenciales de proveedores externos.
 */
@org.springframework.modulith.ApplicationModule(displayName = "Providers")
package com.kitlisto.providers;
