-- KitListo V2: identidad y tenancy (app_user, tenant, tenant_membership) + tablas de Spring Session JDBC.
-- Ejecuta kitlisto_migrator (Flyway). kitlisto_app no tiene DDL: por eso las tablas de sesion se crean aca.
--
-- Contexto de sesion que fija el backend por transaccion (set_config(..., true)):
--   app.user_id   = usuario autenticado (UUID)    app.tenant_id = libreria activa (UUID)
-- Sin valor (o vacio) las funciones devuelven NULL y las politicas no coinciden con nada (fail-closed).
-- Reglas: toda funcion lleva SET search_path = pg_catalog, public, no es SECURITY DEFINER y su EXECUTE se concede
-- explicito (01-roles.sh revoca EXECUTE a PUBLIC por defecto en funciones nuevas del migrator).

CREATE FUNCTION app_current_tenant_id() RETURNS uuid
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;
CREATE FUNCTION app_current_user_id() RETURNS uuid
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT nullif(current_setting('app.user_id', true), '')::uuid $$;
REVOKE ALL ON FUNCTION app_current_tenant_id(), app_current_user_id() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_current_tenant_id(), app_current_user_id() TO kitlisto_app;

-- Funcion de trigger: PostgreSQL solo exige EXECUTE al crear el trigger (lo hace el migrator, duenio); al
-- dispararse no se comprueba, por eso kitlisto_app NO recibe EXECUTE sobre ella.
CREATE FUNCTION set_updated_at() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN NEW.updated_at := now(); RETURN NEW; END $$;
REVOKE ALL ON FUNCTION set_updated_at() FROM PUBLIC;

-- ---------------------------------------------------------------------------------------------------
-- app_user: SIN RLS. El login busca por email ANTES de conocer user/tenant, no tiene columna tenant_id
-- (un usuario puede pertenecer a varias librerias) y no es dato comercial. Proteccion: kitlisto_app sin
-- DELETE; la autorizacion vive en el backend; password_hash nunca se expone por API.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE app_user (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  email         varchar(254) NOT NULL,
  password_hash varchar(255) NOT NULL,
  display_name  varchar(120) NOT NULL,
  status        varchar(16)  NOT NULL DEFAULT 'ACTIVE',
  platform_role varchar(32),
  created_at    timestamptz  NOT NULL DEFAULT now(),
  updated_at    timestamptz  NOT NULL DEFAULT now(),
  data_origin   varchar(16)  NOT NULL,
  CONSTRAINT app_user_email_normalized CHECK (email = lower(btrim(email)) AND email <> ''),
  CONSTRAINT app_user_status_chk CHECK (status IN ('ACTIVE', 'DISABLED')),
  CONSTRAINT app_user_platform_role_chk CHECK (platform_role IS NULL OR platform_role = 'PLATFORM_ADMIN'),
  CONSTRAINT app_user_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
-- Unicidad case-insensitive (sin extension citext). El backend normaliza email a minusculas y consulta por lower(email).
CREATE UNIQUE INDEX app_user_email_uk ON app_user (lower(email));
CREATE TRIGGER app_user_set_updated_at BEFORE UPDATE ON app_user
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------
-- tenant (libreria): CON RLS. Visible si es el tenant activo o si el usuario activo es miembro (para
-- listar "mis librerias" en el login, antes de elegir tenant). Escritura solo sobre el tenant activo
-- (al crear una libreria el backend genera el UUID y lo fija como app.tenant_id antes del INSERT).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE tenant (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  name        varchar(160) NOT NULL,
  slug        varchar(63)  NOT NULL,
  status      varchar(16)  NOT NULL DEFAULT 'PENDING',
  created_at  timestamptz  NOT NULL DEFAULT now(),
  updated_at  timestamptz  NOT NULL DEFAULT now(),
  data_origin varchar(16)  NOT NULL,
  CONSTRAINT tenant_slug_format CHECK (slug ~ '^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$'),
  CONSTRAINT tenant_status_chk CHECK (status IN ('PENDING', 'VERIFIED', 'SUSPENDED')),
  CONSTRAINT tenant_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE UNIQUE INDEX tenant_slug_uk ON tenant (slug);
CREATE TRIGGER tenant_set_updated_at BEFORE UPDATE ON tenant
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- tenant_membership: CON RLS. Se lee en el login por user_id (antes de fijar tenant) y dentro del tenant
-- por tenant_id. Escritura solo dentro del tenant activo.
CREATE TABLE tenant_membership (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  user_id     uuid        NOT NULL REFERENCES app_user (id),
  role        varchar(24) NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  updated_at  timestamptz NOT NULL DEFAULT now(),
  data_origin varchar(16) NOT NULL,
  CONSTRAINT tenant_membership_role_chk CHECK (role IN ('BOOKSTORE_OWNER', 'BOOKSTORE_STAFF')),
  CONSTRAINT tenant_membership_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT tenant_membership_tenant_user_uk UNIQUE (tenant_id, user_id)
);
-- Maximo un propietario por libreria.
CREATE UNIQUE INDEX tenant_membership_one_owner_uk ON tenant_membership (tenant_id) WHERE role = 'BOOKSTORE_OWNER';
CREATE INDEX tenant_membership_user_idx ON tenant_membership (user_id);
CREATE TRIGGER tenant_membership_set_updated_at BEFORE UPDATE ON tenant_membership
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE tenant_membership ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant_membership FORCE ROW LEVEL SECURITY;
CREATE POLICY membership_select ON tenant_membership FOR SELECT
  USING (tenant_id = app_current_tenant_id() OR user_id = app_current_user_id());
CREATE POLICY membership_insert ON tenant_membership FOR INSERT
  WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY membership_update ON tenant_membership FOR UPDATE
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY membership_delete ON tenant_membership FOR DELETE
  USING (tenant_id = app_current_tenant_id());

ALTER TABLE tenant ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_select ON tenant FOR SELECT
  USING (id = app_current_tenant_id()
         OR id IN (SELECT m.tenant_id FROM tenant_membership m WHERE m.user_id = app_current_user_id()));
CREATE POLICY tenant_insert ON tenant FOR INSERT WITH CHECK (id = app_current_tenant_id());
CREATE POLICY tenant_update ON tenant FOR UPDATE
  USING (id = app_current_tenant_id()) WITH CHECK (id = app_current_tenant_id());

-- ---------------------------------------------------------------------------------------------------
-- Spring Session JDBC (esquema oficial PostgreSQL). Sin RLS: la sesion se resuelve antes de conocer
-- user/tenant. No guardar datos sensibles en atributos de sesion.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE SPRING_SESSION (
  PRIMARY_ID            CHAR(36) NOT NULL,
  SESSION_ID            CHAR(36) NOT NULL,
  CREATION_TIME         BIGINT   NOT NULL,
  LAST_ACCESS_TIME      BIGINT   NOT NULL,
  MAX_INACTIVE_INTERVAL INT      NOT NULL,
  EXPIRY_TIME           BIGINT   NOT NULL,
  PRINCIPAL_NAME        VARCHAR(100),
  CONSTRAINT SPRING_SESSION_PK PRIMARY KEY (PRIMARY_ID)
);
CREATE UNIQUE INDEX SPRING_SESSION_IX1 ON SPRING_SESSION (SESSION_ID);
CREATE INDEX SPRING_SESSION_IX2 ON SPRING_SESSION (EXPIRY_TIME);
CREATE INDEX SPRING_SESSION_IX3 ON SPRING_SESSION (PRINCIPAL_NAME);

CREATE TABLE SPRING_SESSION_ATTRIBUTES (
  SESSION_PRIMARY_ID CHAR(36)     NOT NULL,
  ATTRIBUTE_NAME     VARCHAR(200) NOT NULL,
  ATTRIBUTE_BYTES    BYTEA        NOT NULL,
  CONSTRAINT SPRING_SESSION_ATTRIBUTES_PK PRIMARY KEY (SESSION_PRIMARY_ID, ATTRIBUTE_NAME),
  CONSTRAINT SPRING_SESSION_ATTRIBUTES_FK FOREIGN KEY (SESSION_PRIMARY_ID)
    REFERENCES SPRING_SESSION (PRIMARY_ID) ON DELETE CASCADE
);

-- ---------------------------------------------------------------------------------------------------
-- GRANTs explicitos para kitlisto_app: no hay default privileges de DML, cada tabla concede lo minimo.
-- app_user: UPDATE solo de password_hash (rehash en login). status y platform_role NO son modificables por la
-- app (updated_at lo fija el trigger, que no requiere privilegio de columna).
-- ---------------------------------------------------------------------------------------------------
GRANT SELECT, INSERT ON app_user TO kitlisto_app;
GRANT UPDATE (password_hash) ON app_user TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE ON tenant TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON tenant_membership TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON SPRING_SESSION, SPRING_SESSION_ATTRIBUTES TO kitlisto_app;

-- El historial de Flyway: la app no debe tocarlo (defensivo; ya no hereda default privileges).
REVOKE ALL ON flyway_schema_history FROM kitlisto_app;
