-- Fase 6b: denuncias de conversaciones (pedido o consulta) por una de las partes y moderacion por el admin de
-- plataforma. La denuncia no lleva texto libre. El admin ve metadatos de las conversaciones denunciadas y lee el texto
-- de los mensajes SOLO mientras haya una denuncia abierta (lo impone la base). Puede cerrar la conversacion.
-- El borrado por plazo no se frena por una denuncia: al anonimizar un pedido se borran tambien sus denuncias.

CREATE TABLE conversation_report (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id        uuid         NOT NULL,
  conversation_id  uuid         NOT NULL,
  reporter         varchar(16)  NOT NULL,
  reporter_user_id uuid,
  reason           varchar(32)  NOT NULL,
  status           varchar(16)  NOT NULL DEFAULT 'OPEN',
  resolution_note  varchar(300),
  resolved_by      uuid,
  resolved_at      timestamptz,
  created_at       timestamptz  NOT NULL DEFAULT now(),
  data_origin      varchar(16)  NOT NULL,
  CONSTRAINT conversation_report_conversation_fk FOREIGN KEY (conversation_id, tenant_id)
    REFERENCES conversation (id, tenant_id),
  CONSTRAINT conversation_report_resolver_fk FOREIGN KEY (resolved_by) REFERENCES app_user (id),
  CONSTRAINT conversation_report_reporter_chk CHECK ((reporter = 'BUYER' AND reporter_user_id IS NULL)
                                                     OR (reporter = 'BOOKSTORE' AND reporter_user_id IS NOT NULL)),
  CONSTRAINT conversation_report_reason_chk CHECK (reason IN ('ACOSO', 'SPAM', 'FRAUDE', 'DATOS_DE_TERCEROS',
                                                              'CONTENIDO_INAPROPIADO', 'OTRO')),
  CONSTRAINT conversation_report_status_chk CHECK (status IN ('OPEN', 'DISMISSED', 'ACTION_TAKEN')),
  CONSTRAINT conversation_report_resolved_chk CHECK (
    (status = 'OPEN' AND resolved_by IS NULL AND resolved_at IS NULL AND resolution_note IS NULL)
    OR (status <> 'OPEN' AND resolved_by IS NOT NULL AND resolved_at IS NOT NULL)),
  CONSTRAINT conversation_report_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
-- Una denuncia abierta por conversacion y parte (repetir devuelve la existente).
CREATE UNIQUE INDEX conversation_report_open_uk ON conversation_report (conversation_id, reporter) WHERE status = 'OPEN';
CREATE INDEX conversation_report_status_idx ON conversation_report (status, created_at DESC);

-- Cierre por moderacion: nadie vuelve a escribir; ambas partes siguen viendo lo que habia.
ALTER TABLE conversation ADD COLUMN moderation_closed_at timestamptz;

ALTER TABLE conversation_report ENABLE ROW LEVEL SECURITY;
ALTER TABLE conversation_report FORCE ROW LEVEL SECURITY;
-- Las partes (transaccion fijada al tenant) crean y ven sus denuncias, y las borran solo al anonimizar el pedido.
-- No pueden resolverlas: no hay politica UPDATE de tenant.
CREATE POLICY conversation_report_tenant_select ON conversation_report FOR SELECT
  USING (tenant_id = app_current_tenant_id());
CREATE POLICY conversation_report_tenant_insert ON conversation_report FOR INSERT
  WITH CHECK (tenant_id = app_current_tenant_id() AND status = 'OPEN');
CREATE POLICY conversation_report_tenant_delete ON conversation_report FOR DELETE
  USING (tenant_id = app_current_tenant_id());
-- Admin de plataforma: lee todas y resuelve las abiertas (queda registrado quien).
CREATE POLICY conversation_report_admin_select ON conversation_report FOR SELECT USING (app_is_platform_admin());
CREATE POLICY conversation_report_admin_update ON conversation_report FOR UPDATE
  USING (app_is_platform_admin() AND status = 'OPEN')
  WITH CHECK (app_is_platform_admin() AND resolved_by = app_current_user_id());

GRANT SELECT, INSERT, DELETE ON conversation_report TO kitlisto_app;
GRANT UPDATE (status, resolution_note, resolved_by, resolved_at) ON conversation_report TO kitlisto_app;

-- Conversaciones denunciadas: el admin ve sus metadatos (cualquier estado de la denuncia) y puede cerrarlas mientras
-- haya una denuncia abierta.
CREATE POLICY conversation_admin_select ON conversation FOR SELECT
  USING (app_is_platform_admin() AND EXISTS (SELECT 1 FROM conversation_report r WHERE r.conversation_id = conversation.id));
CREATE POLICY conversation_admin_update ON conversation FOR UPDATE
  USING (app_is_platform_admin()
         AND EXISTS (SELECT 1 FROM conversation_report r WHERE r.conversation_id = conversation.id AND r.status = 'OPEN'))
  WITH CHECK (app_is_platform_admin());

-- Texto de los mensajes: solo con una denuncia abierta sobre esa conversacion.
CREATE POLICY message_admin_select ON message FOR SELECT
  USING (app_is_platform_admin() AND EXISTS (SELECT 1 FROM conversation_report r
                                              WHERE r.conversation_id = message.conversation_id
                                                AND r.status = 'OPEN'));

-- En modo admin solo se puede cerrar la conversacion (estado y fechas de cierre); el resto queda intacto.
CREATE FUNCTION guard_conversation_admin_update() RETURNS trigger
  LANGUAGE plpgsql SET search_path = pg_catalog, public
  AS $$
BEGIN
  IF app_is_platform_admin()
     AND (to_jsonb(NEW) - 'status' - 'closed_at' - 'moderation_closed_at' - 'updated_at')
         IS DISTINCT FROM (to_jsonb(OLD) - 'status' - 'closed_at' - 'moderation_closed_at' - 'updated_at') THEN
    RAISE EXCEPTION 'el admin de plataforma solo puede cerrar la conversacion' USING ERRCODE = '42501';
  END IF;
  IF OLD.moderation_closed_at IS NOT NULL AND NEW.moderation_closed_at IS DISTINCT FROM OLD.moderation_closed_at THEN
    RAISE EXCEPTION 'el cierre por moderacion no se revierte' USING ERRCODE = '42501';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION guard_conversation_admin_update() FROM PUBLIC;
-- El nombre ordena este trigger antes de conversation_set_updated_at.
CREATE TRIGGER conversation_guard_admin_update BEFORE UPDATE ON conversation
  FOR EACH ROW EXECUTE FUNCTION guard_conversation_admin_update();
