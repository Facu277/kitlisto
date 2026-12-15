-- KitListo V15 (6a): administracion de plataforma.
--
-- * Modo admin de plataforma: app.platform_admin = 'on' + app.user_id. app_is_platform_admin() solo es verdadera si
--   ademas ese usuario tiene platform_role = 'PLATFORM_ADMIN' y esta ACTIVE: fijar el flag con otro usuario no abre
--   nada. El modo ve y modifica tenant, ve y crea membresias, ve toda la auditoria y gestiona invitaciones. No toca
--   pedidos, ofertas, catalogos, listas ni mensajes (sus politicas no lo mencionan).
-- * Invitaciones de cuenta: el admin crea la cuenta responsable sin contrasena conocida y envia un enlace de un solo
--   uso (solo se guarda su SHA-256). El modo enlace (app.invitation_token_hash) ve y marca usada solo esa invitacion.
-- * app_user: la app puede cambiar status (solo en modo admin, lo impone un trigger) y los datos del segundo factor.
--   platform_role sigue sin poder modificarse; al insertar solo se admite en usuarios sinteticos (seed local/demo):
--   un admin real lo da de alta un DBA.

CREATE FUNCTION app_is_platform_admin() RETURNS boolean
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT coalesce(current_setting('app.platform_admin', true), '') = 'on'
               AND EXISTS (SELECT 1 FROM app_user u
                            WHERE u.id = app_current_user_id()
                              AND u.platform_role = 'PLATFORM_ADMIN' AND u.status = 'ACTIVE') $$;
CREATE FUNCTION app_invitation_token_hash() RETURNS text
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT nullif(current_setting('app.invitation_token_hash', true), '') $$;
REVOKE ALL ON FUNCTION app_is_platform_admin(), app_invitation_token_hash() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_is_platform_admin(), app_invitation_token_hash() TO kitlisto_app;

-- ---------------------------------------------------------------------------------------------------
-- app_user: segundo factor (TOTP) y estado.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE app_user ADD COLUMN mfa_secret_enc varchar(200);
ALTER TABLE app_user ADD COLUMN mfa_enabled_at timestamptz;
ALTER TABLE app_user ADD COLUMN mfa_last_step bigint;
ALTER TABLE app_user ADD CONSTRAINT app_user_mfa_enabled_chk CHECK (mfa_enabled_at IS NULL OR mfa_secret_enc IS NOT NULL);

GRANT UPDATE (status, mfa_secret_enc, mfa_enabled_at, mfa_last_step) ON app_user TO kitlisto_app;

-- Cambio de status solo en modo admin y nunca sobre otro admin de plataforma ni sobre uno mismo.
CREATE FUNCTION guard_app_user_status() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF current_setting('is_superuser') = 'on' OR NEW.status IS NOT DISTINCT FROM OLD.status THEN
    RETURN NEW;
  END IF;
  IF NOT app_is_platform_admin() OR OLD.platform_role IS NOT NULL OR OLD.id = app_current_user_id() THEN
    RAISE EXCEPTION 'app_user.status solo lo cambia un admin de plataforma' USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION guard_app_user_status() FROM PUBLIC;
CREATE TRIGGER app_user_status_guard BEFORE UPDATE OF status ON app_user
  FOR EACH ROW EXECUTE FUNCTION guard_app_user_status();

CREATE FUNCTION guard_app_user_platform_role() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF NEW.platform_role IS NOT NULL AND NEW.data_origin <> 'synthetic' AND current_setting('is_superuser') <> 'on' THEN
    RAISE EXCEPTION 'platform_role real solo lo asigna un DBA' USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION guard_app_user_platform_role() FROM PUBLIC;
CREATE TRIGGER app_user_platform_role_guard BEFORE INSERT ON app_user
  FOR EACH ROW EXECUTE FUNCTION guard_app_user_platform_role();

-- ---------------------------------------------------------------------------------------------------
-- tenant: fecha de verificacion (al reactivar una cuenta suspendida vuelve a VERIFIED si alguna vez lo estuvo).
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE tenant ADD COLUMN verified_at timestamptz;
-- El migrator no tiene BYPASSRLS: se quita FORCE solo durante el UPDATE de datos existentes (misma transaccion).
ALTER TABLE tenant NO FORCE ROW LEVEL SECURITY;
UPDATE tenant SET verified_at = updated_at WHERE status = 'VERIFIED';
ALTER TABLE tenant FORCE ROW LEVEL SECURITY;

CREATE POLICY tenant_admin_select ON tenant FOR SELECT USING (app_is_platform_admin());
CREATE POLICY tenant_admin_insert ON tenant FOR INSERT WITH CHECK (app_is_platform_admin());
CREATE POLICY tenant_admin_update ON tenant FOR UPDATE
  USING (app_is_platform_admin()) WITH CHECK (app_is_platform_admin());

CREATE POLICY membership_admin_select ON tenant_membership FOR SELECT USING (app_is_platform_admin());
CREATE POLICY membership_admin_insert ON tenant_membership FOR INSERT WITH CHECK (app_is_platform_admin());

-- Auditoria: el admin lee todo (incluidos los eventos de plataforma) y registra sus acciones con el tenant afectado.
CREATE POLICY audit_admin_select ON audit_log FOR SELECT USING (app_is_platform_admin());
CREATE POLICY audit_admin_insert ON audit_log FOR INSERT
  WITH CHECK (app_is_platform_admin() AND actor_type = 'USER' AND actor_user_id = app_current_user_id());

-- ---------------------------------------------------------------------------------------------------
-- account_invitation: enlace de activacion de la cuenta responsable (72 h, un solo uso, una pendiente por usuario).
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE account_invitation (
  id          uuid PRIMARY KEY,
  user_id     uuid        NOT NULL REFERENCES app_user (id),
  tenant_id   uuid        NOT NULL REFERENCES tenant (id),
  token_hash  char(64)    NOT NULL,
  expires_at  timestamptz NOT NULL,
  used_at     timestamptz,
  revoked_at  timestamptz,
  created_by  uuid        NOT NULL REFERENCES app_user (id),
  created_at  timestamptz NOT NULL DEFAULT now(),
  data_origin varchar(16) NOT NULL,
  CONSTRAINT account_invitation_token_format CHECK (token_hash ~ '^[0-9a-f]{64}$'),
  CONSTRAINT account_invitation_single_end CHECK (used_at IS NULL OR revoked_at IS NULL),
  CONSTRAINT account_invitation_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE UNIQUE INDEX account_invitation_token_uk ON account_invitation (token_hash);
CREATE UNIQUE INDEX account_invitation_one_pending_uk ON account_invitation (user_id)
  WHERE used_at IS NULL AND revoked_at IS NULL;
CREATE INDEX account_invitation_tenant_idx ON account_invitation (tenant_id);

ALTER TABLE account_invitation ENABLE ROW LEVEL SECURITY;
ALTER TABLE account_invitation FORCE ROW LEVEL SECURITY;
CREATE POLICY invitation_admin_select ON account_invitation FOR SELECT USING (app_is_platform_admin());
CREATE POLICY invitation_admin_insert ON account_invitation FOR INSERT
  WITH CHECK (app_is_platform_admin() AND created_by = app_current_user_id());
CREATE POLICY invitation_admin_update ON account_invitation FOR UPDATE
  USING (app_is_platform_admin()) WITH CHECK (app_is_platform_admin());
CREATE POLICY invitation_token_select ON account_invitation FOR SELECT
  USING (token_hash = app_invitation_token_hash());
CREATE POLICY invitation_token_update ON account_invitation FOR UPDATE
  USING (token_hash = app_invitation_token_hash()) WITH CHECK (token_hash = app_invitation_token_hash());

-- En modo enlace se muestra el nombre de la cuenta a activar.
CREATE POLICY tenant_invitation_select ON tenant FOR SELECT
  USING (app_invitation_token_hash() IS NOT NULL
         AND id IN (SELECT i.tenant_id FROM account_invitation i WHERE i.token_hash = app_invitation_token_hash()));

GRANT SELECT, INSERT ON account_invitation TO kitlisto_app;
GRANT UPDATE (used_at, revoked_at) ON account_invitation TO kitlisto_app;
