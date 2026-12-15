-- KitListo en Neon: roles de base de datos. Se ejecuta UNA vez, con psql, conectado a la base `kitlisto` como el
-- dueño que crea Neon (p. ej. neondb_owner, que puede crear roles pero no es superusuario):
--
--   psql "<cadena de conexión DIRECTA de Neon a la base kitlisto>" -v ON_ERROR_STOP=1 \
--        -v mig_pw="<contraseña del migrator>" -v app_pw="<contraseña de la app>" -v dbname=kitlisto \
--        -f infra/neon/roles.sql
--
-- Mismo esquema que infra/db/init/01-roles.sh (Docker local):
--   kitlisto_migrator: dueño de la base y de los objetos; lo usa Flyway (DDL).
--   kitlisto_app:      lo usa la aplicación; sin superusuario, sin BYPASSRLS ni DDL; solo DML concedido por tabla.
-- El orden importa: los permisos de la base y del schema public se ajustan mientras la base todavía es del dueño
-- de Neon, y recién después pasa a kitlisto_migrator.

CREATE ROLE kitlisto_migrator LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'mig_pw';
CREATE ROLE kitlisto_app      LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'app_pw';

REVOKE ALL ON DATABASE :"dbname" FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE :"dbname" TO kitlisto_migrator;
GRANT CONNECT ON DATABASE :"dbname" TO kitlisto_app;

REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO kitlisto_migrator;
GRANT USAGE ON SCHEMA public TO kitlisto_app;

-- Para ceder la base y fijar privilegios por defecto hay que poder actuar como kitlisto_migrator: membresía temporal.
GRANT kitlisto_migrator TO CURRENT_USER;
ALTER DATABASE :"dbname" OWNER TO kitlisto_migrator;
-- Mínimo privilegio: las funciones nuevas del migrator no son ejecutables por PUBLIC (cada migración concede
-- EXECUTE a kitlisto_app solo donde hace falta).
ALTER DEFAULT PRIVILEGES FOR ROLE kitlisto_migrator REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
REVOKE kitlisto_migrator FROM CURRENT_USER;
