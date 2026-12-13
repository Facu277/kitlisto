# Alcance y requisitos

## MVP incluido
- Cuentas y autenticación de instituciones, librerías, empleados, familias y administración.
- Verificación de instituciones y librerías.
- Ciclos lectivos, Inicial/Primario, salas y grados configurables.
- Listas escolares con artículos, cantidades, obligatoriedad, notas, versión y vigencia.
- Catálogo propio por librería: productos, categorías, marcas, variantes, precios e imágenes.
- Importación CSV con vista previa y validaciones.
- Mapeo de productos a artículos requeridos y sustituciones.
- Constructor de kits y ofertas; varias ofertas por lista y por librería.
- Precio, stock manual de kits completos, vigencia, sucursal y retiro.
- Portal público con filtros y comparación de ofertas.
- Solicitudes, reservas, pedidos y estados.
- Tres modalidades configurables por librería: pago en local, seña, pago online.
- Mensajería interna y notificaciones simuladas.
- Enlace WhatsApp precompletado, sin envío automático.
- Paneles institucional, comercial y administrativo.
- Auditoría y aceptación versionada de documentos legales.

## Fuera del MVP
POS/ERP, sincronización de inventario de productos, facturación electrónica, logística, carrito multi-vendedor, split payment real, WhatsApp Business API, email real, OCR/IA, apps nativas, reseñas avanzadas e integraciones con sistemas de terceros.

## Requisitos no funcionales
Seguridad y autorización en backend; aislamiento tenant; transacciones para stock/pedidos; paginación e índices; responsive y accesibilidad; logs estructurados sin datos sensibles; migraciones reproducibles; documentación API.

## Reglas
- Oferta asociada a versión específica de lista.
- Pedido asociado a una sola librería.
- Snapshot de precio y composición al confirmar pedido.
- No confiar en totales, stock, tenant o estados enviados por el frontend.
