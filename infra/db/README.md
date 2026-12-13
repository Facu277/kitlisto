# Base de datos KitListo (PostgreSQL 18)

## Roles
| Rol | Uso | Permisos |
|---|---|---|
| `kitlisto` (POSTGRES_USER) | superusuario del contenedor, solo administracion local | todo (ignora RLS): la app NO debe usarlo |
| `kitlisto_migrator` | duenio de la BD y los objetos; lo usa Flyway | DDL; LOGIN, NOSUPERUSER, NOBYPASSRLS |
| `kitlisto_app` | la aplicacion en runtime | solo DML explicito por tabla; sin DDL; NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE |

Los roles los crea `infra/db/init/01-roles.sh` (fuera de Flyway) al inicializar un cluster vacio. Contrasenas de
desarrollo local por entorno: `KITLISTO_MIGRATOR_PASSWORD` / `KITLISTO_APP_PASSWORD` (defaults `*_local_only`).
Para reiniciar con roles nuevos: `docker compose -f infra/docker-compose.yml down -v && ... up -d`.

## RLS
Toda tabla con `tenant_id` tiene `ENABLE` + `FORCE ROW LEVEL SECURITY`. Las politicas usan
`app_current_tenant_id()` = `nullif(current_setting('app.tenant_id', true), '')::uuid` (y `app_current_user_id()`
para `app.user_id`). Sin variable la funcion da NULL y no se ve ni escribe nada (fail-closed). El backend debe fijar
las variables por transaccion: `SELECT set_config('app.tenant_id', ?, true)` / `set_config('app.user_id', ?, true)`
(`true` = local a la transaccion; no usar `false` con pools de conexiones). RLS es defensa adicional: la autorizacion
sigue en el backend.
Sin RLS (a proposito): `app_user` (login por email antes de conocer tenant), `spring_session*` (sesion previa a tenant).
`tenant` y `tenant_membership` usan RLS por tenant activo o por `app.user_id` (listar mis librerias en el login).
`audit_log` es append-only (app: solo SELECT/INSERT + trigger anti UPDATE/DELETE/TRUNCATE salvo superusuario).
Columna `actor_type` (`USER`/`GUEST`/`SYSTEM`, NOT NULL, sin default: la fija el backend). Politica INSERT: `tenant_id`
NULL (evento de plataforma) solo si `app.tenant_id` NO esta fijado; con tenant fijado, `tenant_id` debe ser ese tenant.
Una transaccion de tenant no puede insertar filas de plataforma, y las de plataforma no son legibles por la app.
El trigger es la funcion generica `forbid_update_delete()` (reutilizable para futuros ledgers append-only).

## Privilegios (minimo por defecto)
- `01-roles.sh` NO concede DML ni secuencias por defecto a `kitlisto_app`. Cada migracion hace `GRANT` explicito por tabla
  (y `GRANT USAGE` sobre secuencias si las hubiera).
- `ALTER DEFAULT PRIVILEGES FOR ROLE kitlisto_migrator REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC`: las funciones nuevas no
  son ejecutables por nadie salvo el duenio; cada migracion concede `EXECUTE` explicito solo a las que la app invoca
  (hoy `app_current_tenant_id`, `app_current_user_id`; las funciones de trigger no lo necesitan: EXECUTE se exige al crear el trigger).
- `app_user`: SELECT/INSERT y `UPDATE (password_hash)` solo por columna (rehash en login). `status` y `platform_role` no son
  modificables por la app.
- Toda funcion en `public` lleva `SET search_path = pg_catalog, public` y no es `SECURITY DEFINER`.

## Testcontainers
Montar el script en el contenedor `postgres:18-alpine` (misma imagen que compose):
```java
new PostgreSQLContainer<>("postgres:18-alpine")
    .withCopyFileToContainer(MountableFile.forHostPath("../infra/db/init/01-roles.sh"),
        "/docker-entrypoint-initdb.d/01-roles.sh");
```
(`withInitScript` NO sirve: ejecuta SQL, este es .sh.) Flyway: URL del contenedor con `kitlisto_migrator`;
aplicacion: `kitlisto_app`. El nombre de BD del contenedor debe coincidir con `POSTGRES_DB` (lo lee el script).

## Reglas para nuevas migraciones (usuario `kitlisto_migrator`)
1. Tabla comercial: `tenant_id uuid NOT NULL REFERENCES tenant(id)`, `data_origin` NOT NULL sin default, `UNIQUE (id, tenant_id)` si sera referenciada.
2. `ALTER TABLE t ENABLE ROW LEVEL SECURITY; ALTER TABLE t FORCE ROW LEVEL SECURITY;` + politicas USING y WITH CHECK con `app_current_tenant_id()`.
3. Al final: `GRANT <minimo> ON t TO kitlisto_app;` explicito (no hay default privileges de DML; preferir `UPDATE (cols)` por columna para tablas sensibles). Secuencias: `GRANT USAGE` explicito.
3b. Funciones: `SET search_path = pg_catalog, public`, nunca `SECURITY DEFINER`, y `GRANT EXECUTE` explicito solo si la app (o una politica) la invoca.
4. Dinero `NUMERIC(14,2)` + `currency`; timestamps `timestamptz`; nunca DDL desde la app.
5. Probar con `kitlisto_app`: sin tenant 0 filas, cruce de tenant falla.
