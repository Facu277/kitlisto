-- Fase 4a: ofertas de librerias. Una oferta contiene su kit (lineas) y sus datos comerciales, y queda atada a una
-- version especifica de lista escolar. En 4a solo hay borradores; el ciclo de vida y el stock llegan en 4b.

CREATE TABLE offer (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id       uuid          NOT NULL,
  tenant_kind     varchar(16)   NOT NULL DEFAULT 'BOOKSTORE',
  list_version_id uuid          NOT NULL REFERENCES school_list_version (id),
  title           varchar(120)  NOT NULL,
  description     varchar(1000),
  status          varchar(16)   NOT NULL DEFAULT 'DRAFT',
  price           numeric(14,2),
  currency        char(3)       NOT NULL DEFAULT 'ARS',
  available_kits  integer       NOT NULL DEFAULT 0,
  valid_from      date,
  valid_until     date,
  pay_at_store    boolean       NOT NULL DEFAULT false,
  deposit_type    varchar(16),
  deposit_value   numeric(14,2),
  pay_online      boolean       NOT NULL DEFAULT false,
  revision        integer       NOT NULL DEFAULT 0,
  created_at      timestamptz   NOT NULL DEFAULT now(),
  updated_at      timestamptz   NOT NULL DEFAULT now(),
  data_origin     varchar(16)   NOT NULL,
  CONSTRAINT offer_tenant_kind_chk CHECK (tenant_kind = 'BOOKSTORE'),
  CONSTRAINT offer_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT offer_status_chk CHECK (status IN ('DRAFT', 'PUBLISHED', 'PAUSED', 'OUT_OF_STOCK', 'EXPIRED', 'ARCHIVED')),
  CONSTRAINT offer_title_chk CHECK (btrim(title) <> ''),
  CONSTRAINT offer_description_chk CHECK (description IS NULL OR btrim(description) <> ''),
  CONSTRAINT offer_price_chk CHECK (price IS NULL OR price >= 0),
  CONSTRAINT offer_currency_chk CHECK (currency = 'ARS'),
  CONSTRAINT offer_available_kits_chk CHECK (available_kits >= 0),
  CONSTRAINT offer_validity_chk CHECK (valid_from IS NULL OR valid_until IS NULL OR valid_until >= valid_from),
  -- Sena: sin sena (ambos nulos), monto fijo positivo o porcentaje entero 1..99.
  CONSTRAINT offer_deposit_chk CHECK (
    (deposit_type IS NULL AND deposit_value IS NULL)
    OR (deposit_type = 'FIXED' AND deposit_value > 0)
    OR (deposit_type = 'PERCENT' AND deposit_value BETWEEN 1 AND 99 AND deposit_value = trunc(deposit_value))),
  CONSTRAINT offer_revision_chk CHECK (revision >= 0),
  CONSTRAINT offer_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT offer_id_tenant_uk UNIQUE (id, tenant_id),
  -- Destino de la FK de las lineas: garantiza que la linea use la misma version de lista que la oferta.
  CONSTRAINT offer_id_tenant_version_uk UNIQUE (id, tenant_id, list_version_id)
);
CREATE INDEX offer_tenant_status_idx ON offer (tenant_id, status);
CREATE INDEX offer_tenant_version_idx ON offer (tenant_id, list_version_id);
CREATE TRIGGER offer_set_updated_at BEFORE UPDATE ON offer
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Linea del kit: un producto propio para un articulo de la version de la oferta.
CREATE TABLE offer_item (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id       uuid         NOT NULL,
  offer_id        uuid         NOT NULL,
  list_version_id uuid         NOT NULL,
  item_position   smallint     NOT NULL,
  product_id      uuid         NOT NULL,
  quantity        smallint     NOT NULL,
  created_at      timestamptz  NOT NULL DEFAULT now(),
  data_origin     varchar(16)  NOT NULL,
  CONSTRAINT offer_item_offer_fk FOREIGN KEY (offer_id, tenant_id, list_version_id)
    REFERENCES offer (id, tenant_id, list_version_id),
  CONSTRAINT offer_item_list_item_fk FOREIGN KEY (list_version_id, item_position)
    REFERENCES school_list_item (version_id, position),
  CONSTRAINT offer_item_product_fk FOREIGN KEY (product_id, tenant_id) REFERENCES product (id, tenant_id),
  CONSTRAINT offer_item_quantity_chk CHECK (quantity BETWEEN 1 AND 999),
  CONSTRAINT offer_item_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT offer_item_position_uk UNIQUE (offer_id, item_position)
);

-- Sucursales de retiro de la oferta (propias).
CREATE TABLE offer_store (
  offer_id    uuid        NOT NULL,
  tenant_id   uuid        NOT NULL,
  store_id    uuid        NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  data_origin varchar(16) NOT NULL,
  PRIMARY KEY (offer_id, store_id),
  CONSTRAINT offer_store_offer_fk FOREIGN KEY (offer_id, tenant_id) REFERENCES offer (id, tenant_id),
  CONSTRAINT offer_store_store_fk FOREIGN KEY (store_id, tenant_id) REFERENCES store (id, tenant_id),
  CONSTRAINT offer_store_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);

ALTER TABLE offer ENABLE ROW LEVEL SECURITY;
ALTER TABLE offer FORCE ROW LEVEL SECURITY;
CREATE POLICY offer_tenant_isolation ON offer FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE offer_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE offer_item FORCE ROW LEVEL SECURITY;
CREATE POLICY offer_item_tenant_isolation ON offer_item FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE offer_store ENABLE ROW LEVEL SECURITY;
ALTER TABLE offer_store FORCE ROW LEVEL SECURITY;
CREATE POLICY offer_store_tenant_isolation ON offer_store FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

-- Las ofertas no se borran (se archivan en 4b); lineas y sucursales se reemplazan completas al guardar.
GRANT SELECT, INSERT, UPDATE ON offer TO kitlisto_app;
GRANT SELECT, INSERT, DELETE ON offer_item TO kitlisto_app;
GRANT SELECT, INSERT, DELETE ON offer_store TO kitlisto_app;
