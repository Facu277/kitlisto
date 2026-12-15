-- Fase 5c: conversacion por pedido entre el comprador (con su enlace privado) y la libreria, avisos por email simulado
-- (sin el texto del mensaje) y reenvio del enlace privado. Solo texto; nunca datos de alumnos.

-- Conversacion: una por pedido. kind queda abierto para las consultas sobre ofertas (5d).
CREATE TABLE conversation (
  id                    uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id             uuid        NOT NULL,
  kind                  varchar(16) NOT NULL,
  order_id              uuid        NOT NULL,
  offer_id              uuid        NOT NULL,
  -- Leido hasta el mensaje con esta secuencia (no por hora: dos mensajes pueden compartir instante).
  buyer_read_seq        bigint      NOT NULL DEFAULT 0,
  bookstore_read_seq    bigint      NOT NULL DEFAULT 0,
  buyer_notified_at     timestamptz,
  bookstore_notified_at timestamptz,
  created_at            timestamptz NOT NULL DEFAULT now(),
  updated_at            timestamptz NOT NULL DEFAULT now(),
  data_origin           varchar(16) NOT NULL,
  CONSTRAINT conversation_tenant_uk UNIQUE (id, tenant_id),
  CONSTRAINT conversation_order_fk FOREIGN KEY (order_id, tenant_id) REFERENCES customer_order (id, tenant_id),
  CONSTRAINT conversation_kind_chk CHECK (kind = 'ORDER'),
  CONSTRAINT conversation_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE UNIQUE INDEX conversation_order_uk ON conversation (order_id);
CREATE TRIGGER conversation_set_updated_at BEFORE UPDATE ON conversation
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Mensajes: no se editan; se borran solo al anonimizar el pedido.
CREATE TABLE message (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  seq             bigint        GENERATED ALWAYS AS IDENTITY,
  tenant_id       uuid          NOT NULL,
  conversation_id uuid          NOT NULL,
  author          varchar(16)   NOT NULL,
  author_user_id  uuid,
  body            varchar(1000) NOT NULL,
  created_at      timestamptz   NOT NULL DEFAULT now(),
  data_origin     varchar(16)   NOT NULL,
  CONSTRAINT message_conversation_fk FOREIGN KEY (conversation_id, tenant_id) REFERENCES conversation (id, tenant_id),
  CONSTRAINT message_author_chk CHECK ((author = 'BUYER' AND author_user_id IS NULL)
                                       OR (author = 'BOOKSTORE' AND author_user_id IS NOT NULL)),
  CONSTRAINT message_body_chk CHECK (btrim(body) <> ''),
  CONSTRAINT message_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE INDEX message_conversation_idx ON message (conversation_id, created_at, seq);

ALTER TABLE conversation ENABLE ROW LEVEL SECURITY;
ALTER TABLE conversation FORCE ROW LEVEL SECURITY;
CREATE POLICY conversation_tenant_isolation ON conversation FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());
ALTER TABLE message ENABLE ROW LEVEL SECURITY;
ALTER TABLE message FORCE ROW LEVEL SECURITY;
CREATE POLICY message_tenant_isolation ON message FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

-- DELETE solo lo usa la anonimizacion (transaccion fijada al tenant del pedido).
GRANT SELECT, INSERT, UPDATE, DELETE ON conversation TO kitlisto_app;
GRANT SELECT, INSERT, DELETE ON message TO kitlisto_app;

-- Reenvio del enlace: modo de busqueda por codigo de pedido (solo lectura, sin tenant ni usuario). El codigo es unico
-- por libreria, asi que puede devolver mas de un pedido; el backend compara el email y responde siempre lo mismo.
CREATE FUNCTION app_order_lookup_code() RETURNS text
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT CASE WHEN app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL
                    THEN nullif(current_setting('app.order_lookup_code', true), '') END $$;
REVOKE ALL ON FUNCTION app_order_lookup_code() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_order_lookup_code() TO kitlisto_app;

CREATE POLICY customer_order_code_lookup_select ON customer_order FOR SELECT
  USING (app_order_lookup_code() IS NOT NULL AND code = app_order_lookup_code() AND anonymized_at IS NULL);

-- Limite de reenvios por pedido.
ALTER TABLE customer_order ADD COLUMN link_resent_at timestamptz;
CREATE INDEX customer_order_code_idx ON customer_order (code);
