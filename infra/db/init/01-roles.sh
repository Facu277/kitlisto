#!/bin/sh
# KitListo: roles de base de datos (solo desarrollo local/test/demo). Se ejecuta UNA vez, al inicializar
# un cluster vacio (docker-entrypoint-initdb.d), como el superusuario POSTGRES_USER. Fuera de Flyway.
#   kitlisto_migrator: duenio de la BD y de los objetos; lo usa Flyway (DDL).
#   kitlisto_app:      lo usa la aplicacion; LOGIN sin superuser/bypassrls/DDL; solo DML concedido por tabla.
# Contrasenas de desarrollo local (no son secretos reales); se pueden pasar por entorno.
set -eu

MIGRATOR_PASSWORD="${KITLISTO_MIGRATOR_PASSWORD:-kitlisto_migrator_local_only}"
APP_PASSWORD="${KITLISTO_APP_PASSWORD:-kitlisto_app_local_only}"

psql -v ON_ERROR_STOP=1 \
  -v mig_pw="$MIGRATOR_PASSWORD" -v app_pw="$APP_PASSWORD" -v dbname="$POSTGRES_DB" \
  --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<'EOSQL'
CREATE ROLE kitlisto_migrator LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'mig_pw';
CREATE ROLE kitlisto_app      LOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE PASSWORD :'app_pw';

-- La BD pasa a ser del migrator (en PG15+ el schema public pertenece a pg_database_owner => el migrator puede crear).
ALTER DATABASE :"dbname" OWNER TO kitlisto_migrator;
REVOKE ALL ON DATABASE :"dbname" FROM PUBLIC;
GRANT CONNECT, TEMPORARY ON DATABASE :"dbname" TO kitlisto_migrator;
GRANT CONNECT ON DATABASE :"dbname" TO kitlisto_app;

REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO kitlisto_migrator;
GRANT USAGE ON SCHEMA public TO kitlisto_app;

-- Minimo privilegio por defecto: NO se conceden DML ni secuencias a kitlisto_app automaticamente (cada migracion
-- hace GRANT explicito por tabla). Las funciones nuevas del migrator no son ejecutables por PUBLIC: cada migracion
-- hace GRANT EXECUTE explicito a kitlisto_app solo para las que necesita (sin IN SCHEMA: asi se revoca el PUBLIC implicito).
ALTER DEFAULT PRIVILEGES FOR ROLE kitlisto_migrator REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
EOSQL
