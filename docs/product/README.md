# KitListo — Especificación funcional

Paquete de contexto y requisitos para desarrollar KitListo con Claude Code. Leer en orden: contexto, alcance, actores, procesos, módulos, datos, API, arquitectura, seguridad, simulación y pruebas.

## Decisiones confirmadas
- Marketplace vertical de kits escolares.
- Piloto en Jujuy; arquitectura preparada para Argentina.
- MVP: Nivel Inicial y Primario.
- Las instituciones tienen cuentas propias y publican listas.
- Librerías crean ofertas/kits sobre listas publicadas.
- Cada librería mantiene catálogo, precios y stock independientes.
- Stock MVP: cantidad manual de kits completos por oferta.
- Modelo comercial: suscripción + comisión opcional por operaciones online.
- Cada pedido pertenece a una sola librería.
- Pago configurable por librería: en local, seña o pago online.
- Mensajería interna; email solo avisa que hay actividad, sin cuerpo del mensaje.
- WhatsApp mediante enlace precompletado en MVP.
- Pruebas exclusivamente con datos ficticios y servicios simulados.

## Reglas para Claude Code
Inspeccionar el repositorio antes de editar. No reescribir todo por cambios puntuales. No inventar requisitos. No implementar microservicios en MVP. No usar servicios externos reales ni datos personales reales en local/test/demo. Todo proveedor externo debe tener interfaz y fake provider. No almacenar tarjetas ni datos de alumnos. Preguntar ante ambigüedad relevante.
