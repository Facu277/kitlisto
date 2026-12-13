# Procesos y reglas de negocio

## Publicar lista
Institución crea borrador → selecciona ciclo/nivel/grado → agrega requerimientos y cantidades → envía/publica según permisos → queda versionada y disponible para librerías. Estados: DRAFT, SUBMITTED, PUBLISHED, SUSPENDED, ARCHIVED. Cambios publicados crean versión nueva; no alteran pedidos anteriores.

## Publicar oferta
Librería selecciona lista publicada → crea kit → mapea cada requerimiento a productos propios → define cantidades/sustituciones → precio, stock manual, vigencia, retiro y modalidades de cobro → publica. Estados: DRAFT, PUBLISHED, PAUSED, OUT_OF_STOCK, EXPIRED, ARCHIVED.

## Compra/reserva
Familia selecciona una oferta de un comercio → ingresa datos mínimos del adulto → backend valida disponibilidad en transacción → crea pedido con snapshot → librería confirma/prepara → listo para retirar → completado. Estados: REQUESTED, AWAITING_DEPOSIT, AWAITING_ONLINE_PAYMENT, CONFIRMED, PREPARING, READY_FOR_PICKUP, COMPLETED, CANCELLED, EXPIRED, REJECTED.

## Stock manual
Campo entero no negativo `available_kits` por oferta. Evitar sobreventa con transacciones y locking. Registrar ajustes con actor, fecha y valor anterior/nuevo. Liberar stock según política al cancelar/rechazar/expirar.

## Pagos
- PAY_AT_STORE: pago total en local.
- DEPOSIT: seña fija o porcentual y saldo en local.
- ONLINE: pago online completo.
En local/test/demo solo FakePaymentProvider. Simular aprobado, pendiente, rechazado, expirado y reembolso; no llamar gateways ni almacenar tarjetas.

## Comunicación
Conversación asociada a oferta y opcionalmente pedido. Email solo avisa nueva actividad y no incluye el mensaje. WhatsApp genera enlace y texto; nunca envía en pruebas.

## Reclamos
La librería es vendedor identificado y gestiona producto, preparación, garantías, devoluciones y reclamos conforme a ley. KitListo facilita derivación. No afirmar exención absoluta de responsabilidad de la plataforma.
