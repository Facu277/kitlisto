-- Fase 5a: pedidos de compradores invitados (sin cuenta) con reserva de stock y pago en el local.
-- Un pedido = una oferta = una libreria (tenant). Guarda una copia (snapshot) de lo que el comprador vio: precio,
-- titulo, vendedor, sucursal de retiro y composicion del kit. Datos del adulto responsable: nombre y al menos un
-- canal de contacto (nunca datos de alumnos); se anonimizan tras el plazo de retencion.
--
-- Acceso:
--  * Libreria: RLS por tenant (como el resto de sus datos).
--  * Comprador: modo "token de pedido": transaccion de solo lectura que fija app.order_token_hash (hash SHA-256 del
--    enlace privado) sin tenant ni usuario; solo ve SU pedido. Las acciones (cancelar) corren luego fijadas al tenant.
--  * Mantenimiento (vencer pedidos, anonimizar): transaccion de solo lectura con app.maintenance = on que solo
--    lista pedidos pendientes o cerrados; cada cambio corre luego fijado al tenant del pedido.
-- Ninguna funcion es SECURITY DEFINER.

CREATE FUNCTION app_order_token_hash() RETURNS text
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT CASE WHEN app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL
                    THEN nullif(current_setting('app.order_token_hash', true), '') END $$;
REVOKE ALL ON FUNCTION app_order_token_hash() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_order_token_hash() TO kitlisto_app;

CREATE FUNCTION app_is_maintenance() RETURNS boolean
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT coalesce(current_setting('app.maintenance', true), '') = 'on'
               AND app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL $$;
REVOKE ALL ON FUNCTION app_is_maintenance() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_is_maintenance() TO kitlisto_app;

CREATE TABLE customer_order (
  id                uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id         uuid          NOT NULL,
  tenant_kind       varchar(16)   NOT NULL DEFAULT 'BOOKSTORE',
  code              varchar(16)   NOT NULL,
  offer_id          uuid          NOT NULL,
  store_id          uuid          NOT NULL,
  status            varchar(24)   NOT NULL DEFAULT 'REQUESTED',
  quantity          smallint      NOT NULL,
  payment_method    varchar(16)   NOT NULL,
  -- Snapshot comercial (copia al pedir; no cambia si la oferta cambia).
  offer_title       varchar(120)  NOT NULL,
  seller_name       varchar(160)  NOT NULL,
  unit_price        numeric(14,2) NOT NULL,
  total             numeric(14,2) NOT NULL,
  currency          char(3)       NOT NULL,
  list_label        varchar(300)  NOT NULL,
  store_name        varchar(120)  NOT NULL,
  store_address     varchar(300)  NOT NULL,
  store_notes       varchar(500),
  -- Adulto responsable (nulos tras anonimizar).
  buyer_name        varchar(80),
  buyer_email       varchar(254),
  buyer_phone       varchar(20),
  anonymized_at     timestamptz,
  -- Acceso del comprador e idempotencia.
  access_token_hash char(64),
  idempotency_key   uuid          NOT NULL,
  request_hash      char(64)      NOT NULL,
  reject_reason     varchar(300),
  expires_at        timestamptz   NOT NULL,
  closed_at         timestamptz,
  created_at        timestamptz   NOT NULL DEFAULT now(),
  updated_at        timestamptz   NOT NULL DEFAULT now(),
  data_origin       varchar(16)   NOT NULL,
  CONSTRAINT customer_order_tenant_kind_chk CHECK (tenant_kind = 'BOOKSTORE'),
  CONSTRAINT customer_order_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT customer_order_offer_fk FOREIGN KEY (offer_id, tenant_id) REFERENCES offer (id, tenant_id),
  CONSTRAINT customer_order_store_fk FOREIGN KEY (store_id, tenant_id) REFERENCES store (id, tenant_id),
  CONSTRAINT customer_order_status_chk CHECK (status IN ('REQUESTED', 'AWAITING_DEPOSIT', 'AWAITING_ONLINE_PAYMENT',
    'CONFIRMED', 'PREPARING', 'READY_FOR_PICKUP', 'COMPLETED', 'CANCELLED', 'EXPIRED', 'REJECTED')),
  CONSTRAINT customer_order_quantity_chk CHECK (quantity BETWEEN 1 AND 3),
  CONSTRAINT customer_order_payment_chk CHECK (payment_method IN ('PAY_AT_STORE', 'DEPOSIT', 'ONLINE')),
  CONSTRAINT customer_order_price_chk CHECK (unit_price >= 0 AND total = unit_price * quantity),
  CONSTRAINT customer_order_currency_chk CHECK (currency = 'ARS'),
  CONSTRAINT customer_order_code_chk CHECK (code ~ '^KL-[0-9A-F]{8}$'),
  CONSTRAINT customer_order_buyer_chk CHECK (
    (anonymized_at IS NULL AND btrim(buyer_name) <> '' AND (buyer_email IS NOT NULL OR buyer_phone IS NOT NULL))
    OR (anonymized_at IS NOT NULL AND buyer_name IS NULL AND buyer_email IS NULL AND buyer_phone IS NULL
        AND access_token_hash IS NULL)),
  CONSTRAINT customer_order_token_chk CHECK (access_token_hash IS NULL OR access_token_hash ~ '^[0-9a-f]{64}$'),
  CONSTRAINT customer_order_closed_chk CHECK (
    (status IN ('COMPLETED', 'CANCELLED', 'EXPIRED', 'REJECTED')) = (closed_at IS NOT NULL)),
  CONSTRAINT customer_order_anonymized_chk CHECK (anonymized_at IS NULL OR closed_at IS NOT NULL),
  CONSTRAINT customer_order_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT customer_order_id_tenant_uk UNIQUE (id, tenant_id),
  CONSTRAINT customer_order_code_uk UNIQUE (tenant_id, code)
);
-- Globales: la clave de idempotencia y el hash del enlace identifican un unico pedido en todo el sistema.
CREATE UNIQUE INDEX customer_order_idempotency_uk ON customer_order (idempotency_key);
CREATE UNIQUE INDEX customer_order_token_uk ON customer_order (access_token_hash) WHERE access_token_hash IS NOT NULL;
CREATE INDEX customer_order_tenant_status_idx ON customer_order (tenant_id, status, created_at DESC);
CREATE INDEX customer_order_expiry_idx ON customer_order (expires_at) WHERE status = 'REQUESTED';
CREATE INDEX customer_order_retention_idx ON customer_order (closed_at) WHERE anonymized_at IS NULL AND closed_at IS NOT NULL;
CREATE TRIGGER customer_order_set_updated_at BEFORE UPDATE ON customer_order
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Composicion del kit al pedir: articulo de la lista y producto incluido (null si el kit no lo cubre).
CREATE TABLE customer_order_item (
  id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id          uuid         NOT NULL,
  order_id           uuid         NOT NULL,
  position           smallint     NOT NULL,
  category           varchar(32)  NOT NULL,
  description        varchar(300) NOT NULL,
  mandatory          boolean      NOT NULL,
  requested_quantity smallint     NOT NULL,
  product_name       varchar(200),
  product_brand      varchar(120),
  product_quantity   smallint,
  data_origin        varchar(16)  NOT NULL,
  CONSTRAINT customer_order_item_order_fk FOREIGN KEY (order_id, tenant_id)
    REFERENCES customer_order (id, tenant_id) ON DELETE CASCADE,
  CONSTRAINT customer_order_item_position_uk UNIQUE (order_id, position),
  CONSTRAINT customer_order_item_product_chk CHECK ((product_name IS NULL) = (product_quantity IS NULL)),
  CONSTRAINT customer_order_item_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);

ALTER TABLE customer_order ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_order FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_order_tenant_isolation ON customer_order FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY customer_order_token_select ON customer_order FOR SELECT
  USING (access_token_hash = app_order_token_hash());
CREATE POLICY customer_order_maintenance_select ON customer_order FOR SELECT
  USING (app_is_maintenance()
         AND (status = 'REQUESTED' OR (closed_at IS NOT NULL AND anonymized_at IS NULL)));

ALTER TABLE customer_order_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_order_item FORCE ROW LEVEL SECURITY;
CREATE POLICY customer_order_item_tenant_isolation ON customer_order_item FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY customer_order_item_token_select ON customer_order_item FOR SELECT
  USING (app_order_token_hash() IS NOT NULL
         AND EXISTS (SELECT 1 FROM customer_order o WHERE o.id = order_id
                       AND o.access_token_hash = app_order_token_hash()));

-- Los pedidos no se borran (se cierran y se anonimizan).
GRANT SELECT, INSERT, UPDATE ON customer_order TO kitlisto_app;
GRANT SELECT, INSERT ON customer_order_item TO kitlisto_app;
