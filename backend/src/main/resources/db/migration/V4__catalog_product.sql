-- KitListo V4: catalogo minimo (product) con RLS por tenant.
CREATE TABLE product (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid           NOT NULL REFERENCES tenant (id),
  sku         varchar(64)    NOT NULL,
  name        varchar(200)   NOT NULL,
  description text,
  price       numeric(14, 2) NOT NULL,
  currency    char(3)        NOT NULL DEFAULT 'ARS',
  status      varchar(16)    NOT NULL DEFAULT 'ACTIVE',
  created_at  timestamptz    NOT NULL DEFAULT now(),
  updated_at  timestamptz    NOT NULL DEFAULT now(),
  data_origin varchar(16)    NOT NULL,
  CONSTRAINT product_price_chk CHECK (price >= 0),
  CONSTRAINT product_currency_chk CHECK (currency = 'ARS'),
  CONSTRAINT product_status_chk CHECK (status IN ('ACTIVE', 'ARCHIVED')),
  CONSTRAINT product_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  -- SKU interno al tenant, no clave global.
  CONSTRAINT product_tenant_sku_uk UNIQUE (tenant_id, sku),
  -- Permite FKs compuestas (tenant_id, product_id) desde tablas hijas para impedir referencias cruzadas entre tenants.
  CONSTRAINT product_id_tenant_uk UNIQUE (id, tenant_id)
);
CREATE INDEX product_tenant_status_idx ON product (tenant_id, status);
CREATE TRIGGER product_set_updated_at BEFORE UPDATE ON product
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE product ENABLE ROW LEVEL SECURITY;
ALTER TABLE product FORCE ROW LEVEL SECURITY;
CREATE POLICY product_tenant_isolation ON product FOR ALL
  USING (tenant_id = app_current_tenant_id())
  WITH CHECK (tenant_id = app_current_tenant_id());

-- Sin DELETE: los productos se archivan (los snapshots de pedidos no dependen de esta fila).
GRANT SELECT, INSERT, UPDATE ON product TO kitlisto_app;
