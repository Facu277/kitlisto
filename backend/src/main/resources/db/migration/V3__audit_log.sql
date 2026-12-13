-- KitListo V3: bitacora de auditoria append-only con RLS.
-- tenant_id NULL = evento de plataforma (login fallido sin tenant, acciones de PLATFORM_ADMIN, etc.); solo se
-- puede insertar con app.tenant_id sin fijar. actor_type distingue quien actua (sin default: lo fija el backend).
-- No guardar en metadata contraseñas, tokens ni contenido de mensajes.
CREATE TABLE audit_log (
  id            uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id     uuid REFERENCES tenant (id),
  actor_user_id uuid REFERENCES app_user (id),
  actor_type    text         NOT NULL,
  action        varchar(80)  NOT NULL,
  entity_type   varchar(80),
  entity_id     uuid,
  outcome       varchar(16)  NOT NULL DEFAULT 'SUCCESS',
  request_id    varchar(64),
  metadata      jsonb        NOT NULL DEFAULT '{}'::jsonb,
  created_at    timestamptz  NOT NULL DEFAULT now(),
  data_origin   varchar(16)  NOT NULL,
  CONSTRAINT audit_log_actor_type_chk CHECK (actor_type IN ('USER', 'GUEST', 'SYSTEM')),
  CONSTRAINT audit_log_outcome_chk CHECK (outcome IN ('SUCCESS', 'FAILURE', 'DENIED')),
  CONSTRAINT audit_log_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE INDEX audit_log_tenant_created_idx ON audit_log (tenant_id, created_at DESC);
CREATE INDEX audit_log_actor_idx ON audit_log (actor_user_id, created_at DESC);
CREATE INDEX audit_log_entity_idx ON audit_log (entity_type, entity_id);

ALTER TABLE audit_log ENABLE ROW LEVEL SECURITY;
ALTER TABLE audit_log FORCE ROW LEVEL SECURITY;
-- Lectura: solo el tenant activo (los eventos de plataforma con tenant_id NULL no son visibles para la app).
CREATE POLICY audit_select ON audit_log FOR SELECT USING (tenant_id = app_current_tenant_id());
CREATE POLICY audit_insert ON audit_log FOR INSERT
  WITH CHECK ((tenant_id IS NULL AND app_current_tenant_id() IS NULL) OR tenant_id = app_current_tenant_id());
-- Sin politicas UPDATE/DELETE: con RLS quedan denegadas. Ademas, trigger (cubre tambien al migrator).

-- Generica y reutilizable por futuros ledgers append-only (TG_TABLE_NAME en el mensaje).
CREATE FUNCTION forbid_update_delete() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF current_setting('is_superuser') = 'on' THEN
    IF TG_OP = 'DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
  END IF;
  RAISE EXCEPTION '% es append-only (% denegado)', TG_TABLE_NAME, TG_OP USING ERRCODE = 'insufficient_privilege';
END $$;
REVOKE ALL ON FUNCTION forbid_update_delete() FROM PUBLIC;
CREATE TRIGGER audit_log_no_update_delete BEFORE UPDATE OR DELETE ON audit_log
  FOR EACH ROW EXECUTE FUNCTION forbid_update_delete();
CREATE TRIGGER audit_log_no_truncate BEFORE TRUNCATE ON audit_log
  FOR EACH STATEMENT EXECUTE FUNCTION forbid_update_delete();

GRANT SELECT, INSERT ON audit_log TO kitlisto_app;
