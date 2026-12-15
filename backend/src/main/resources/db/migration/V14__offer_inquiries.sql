-- Fase 5d: consultas sobre ofertas sin pedido. Un comprador invitado pregunta a la libreria desde una oferta visible,
-- con nombre y email (obligatorio: es la unica forma de avisarle que le respondieron) y recibe un enlace privado (solo
-- se guarda su hash). La consulta se cierra a mano o tras 30 dias sin actividad; a los 180 dias desde la ultima
-- actividad se borran los mensajes y los datos del comprador (plazo PENDIENTE de revision legal). Nunca datos de alumnos.
--
-- Acceso:
--  * Libreria: RLS por tenant.
--  * Comprador: modo "enlace de consulta" (app.inquiry_token_hash) de solo lectura que solo ve SU consulta; luego el
--    backend trabaja fijado al tenant de la consulta.
--  * Reenvio de enlaces: modo "busqueda por email" (app.inquiry_lookup_email) de solo lectura: consultas abiertas de
--    ese email.
--  * Mantenimiento (cerrar inactivas, borrar vencidas): app.maintenance, solo consultas no anonimizadas.
-- Ninguna funcion es SECURITY DEFINER.

ALTER TABLE conversation DROP CONSTRAINT conversation_kind_chk;
ALTER TABLE conversation ALTER COLUMN order_id DROP NOT NULL;
ALTER TABLE conversation
  ADD COLUMN status            varchar(16)  NOT NULL DEFAULT 'OPEN',
  ADD COLUMN offer_title       varchar(200),
  ADD COLUMN seller_name       varchar(200),
  ADD COLUMN buyer_name        varchar(80),
  ADD COLUMN buyer_email       varchar(254),
  ADD COLUMN access_token_hash char(64),
  ADD COLUMN idempotency_key   uuid,
  ADD COLUMN last_activity_at  timestamptz  NOT NULL DEFAULT now(),
  ADD COLUMN closed_at         timestamptz,
  ADD COLUMN anonymized_at     timestamptz,
  ADD COLUMN link_resent_at    timestamptz;
ALTER TABLE conversation
  ADD CONSTRAINT conversation_kind_chk CHECK (
    (kind = 'ORDER' AND order_id IS NOT NULL AND buyer_name IS NULL AND buyer_email IS NULL
       AND access_token_hash IS NULL AND idempotency_key IS NULL AND anonymized_at IS NULL)
    OR (kind = 'INQUIRY' AND order_id IS NULL AND idempotency_key IS NOT NULL AND offer_title IS NOT NULL
       AND seller_name IS NOT NULL
       AND ((anonymized_at IS NULL AND btrim(buyer_name) <> '' AND buyer_email IS NOT NULL
             AND access_token_hash IS NOT NULL)
         OR (anonymized_at IS NOT NULL AND status = 'CLOSED' AND buyer_name IS NULL AND buyer_email IS NULL
             AND access_token_hash IS NULL)))),
  ADD CONSTRAINT conversation_status_chk CHECK (status IN ('OPEN', 'CLOSED')),
  ADD CONSTRAINT conversation_closed_chk CHECK (kind = 'ORDER' OR (status = 'CLOSED') = (closed_at IS NOT NULL)),
  ADD CONSTRAINT conversation_email_chk CHECK (buyer_email IS NULL OR buyer_email = lower(btrim(buyer_email)));
CREATE UNIQUE INDEX conversation_idempotency_uk ON conversation (idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE UNIQUE INDEX conversation_token_uk ON conversation (access_token_hash) WHERE access_token_hash IS NOT NULL;
CREATE INDEX conversation_inquiry_inbox_idx ON conversation (tenant_id, status, last_activity_at DESC)
  WHERE kind = 'INQUIRY';
CREATE INDEX conversation_inquiry_email_idx ON conversation (buyer_email) WHERE kind = 'INQUIRY' AND status = 'OPEN';
CREATE INDEX conversation_inquiry_activity_idx ON conversation (last_activity_at)
  WHERE kind = 'INQUIRY' AND anonymized_at IS NULL;

CREATE FUNCTION app_inquiry_token_hash() RETURNS text
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT CASE WHEN app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL
                    THEN nullif(current_setting('app.inquiry_token_hash', true), '') END $$;
REVOKE ALL ON FUNCTION app_inquiry_token_hash() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_inquiry_token_hash() TO kitlisto_app;

CREATE FUNCTION app_inquiry_lookup_email() RETURNS text
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT CASE WHEN app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL
                    THEN nullif(current_setting('app.inquiry_lookup_email', true), '') END $$;
REVOKE ALL ON FUNCTION app_inquiry_lookup_email() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_inquiry_lookup_email() TO kitlisto_app;

CREATE POLICY conversation_inquiry_token_select ON conversation FOR SELECT
  USING (kind = 'INQUIRY' AND app_inquiry_token_hash() IS NOT NULL AND access_token_hash = app_inquiry_token_hash());
CREATE POLICY conversation_inquiry_email_select ON conversation FOR SELECT
  USING (kind = 'INQUIRY' AND status = 'OPEN' AND app_inquiry_lookup_email() IS NOT NULL
         AND buyer_email = app_inquiry_lookup_email());
CREATE POLICY conversation_maintenance_select ON conversation FOR SELECT
  USING (kind = 'INQUIRY' AND app_is_maintenance() AND anonymized_at IS NULL);
