# Actores, roles y permisos

- `PLATFORM_ADMIN`: verifica instituciones/librerías, modera, configura y audita.
- `INSTITUTION_ADMIN`: administra su institución, ciclos, niveles, grados y listas.
- `BOOKSTORE_OWNER`: administra su comercio, sucursales, empleados, catálogo, kits, ofertas, stock, pagos y pedidos.
- `BOOKSTORE_STAFF`: opera funciones asignadas por el propietario.
- `CUSTOMER/GUEST`: explora ofertas públicas; para solicitar operación entrega datos mínimos del adulto responsable.

## Autorización
- Resolver tenant desde identidad/membership autenticado; nunca confiar en tenant_id del cliente.
- Institución solo gestiona sus propios datos.
- Comercio solo accede a sus recursos.
- Conversaciones/pedidos visibles únicamente para participantes y personal autorizado.
- No solicitar nombre, DNI ni datos del alumno.
- Roles privilegiados no pueden asignarse desde el frontend.
