# Pruebas y criterios de aceptación

## Casos críticos
1. Institución crea/publica lista y genera versión.
2. Institución A no modifica lista de B.
3. Varias librerías crean ofertas para la misma lista.
4. Librería A no accede a productos/pedidos/mensajes de B.
5. Mapeo de productos y sustituciones.
6. Oferta sin stock no permite reservar.
7. Dos solicitudes para última unidad no sobre-venden.
8. Pedido conserva snapshot de precio/composición.
9. Pedido pertenece a un único comercio.
10. Pago fake aprobado/rechazado/pendiente/expirado.
11. Cancelación libera stock según política.
12. Mensajes solo visibles a participantes.
13. Email fake no contiene cuerpo del mensaje.
14. WhatsApp solo genera enlace.
15. Perfiles test/demo no realizan llamadas externas.
16. No se solicitan datos personales de alumnos.
17. Auditoría registra cambios de stock y estados sensibles.

## Criterios
Institución: crea borrador, completa ciclo/nivel/grado/artículos, publica con permiso y versiona.
Librería: ve listas publicadas, asocia productos propios, declara stock no negativo, configura cobro y publica oferta completa.
Familia: filtra, compara, identifica vendedor, solicita con datos mínimos y solo consulta sus pedidos.

## Calidad
Build limpio, migraciones reproducibles, pruebas verdes, no secretos/datos reales, README de ejecución, logs seguros y revisión de aislamiento.
