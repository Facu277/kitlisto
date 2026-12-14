-- Fase 3a: sucursales de librerias y categoria/marca de productos.

-- ------------------------------------------------------------------ sucursales
CREATE TABLE store (
  id           uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id    uuid         NOT NULL,
  tenant_kind  varchar(16)  NOT NULL DEFAULT 'BOOKSTORE',
  name         varchar(100) NOT NULL,
  address_line varchar(200) NOT NULL,
  city         varchar(100) NOT NULL,
  province     varchar(32)  NOT NULL,
  pickup_notes varchar(500),
  status       varchar(16)  NOT NULL DEFAULT 'ACTIVE',
  created_at   timestamptz  NOT NULL DEFAULT now(),
  updated_at   timestamptz  NOT NULL DEFAULT now(),
  data_origin  varchar(16)  NOT NULL,
  -- Solo las librerias tienen sucursales (FK compuesta al tipo de tenant).
  CONSTRAINT store_tenant_kind_chk CHECK (tenant_kind = 'BOOKSTORE'),
  CONSTRAINT store_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT store_status_chk CHECK (status IN ('ACTIVE', 'ARCHIVED')),
  CONSTRAINT store_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  -- Las 24 jurisdicciones argentinas (codigo estable; el nombre visible lo da la interfaz).
  CONSTRAINT store_province_chk CHECK (province IN (
    'BUENOS_AIRES', 'CABA', 'CATAMARCA', 'CHACO', 'CHUBUT', 'CORDOBA', 'CORRIENTES', 'ENTRE_RIOS', 'FORMOSA',
    'JUJUY', 'LA_PAMPA', 'LA_RIOJA', 'MENDOZA', 'MISIONES', 'NEUQUEN', 'RIO_NEGRO', 'SALTA', 'SAN_JUAN',
    'SAN_LUIS', 'SANTA_CRUZ', 'SANTA_FE', 'SANTIAGO_DEL_ESTERO', 'TIERRA_DEL_FUEGO', 'TUCUMAN')),
  CONSTRAINT store_name_chk CHECK (btrim(name) <> ''),
  CONSTRAINT store_address_chk CHECK (btrim(address_line) <> '' AND btrim(city) <> ''),
  -- Destino de FKs compuestas (tenant_id, store_id) desde las ofertas de la Fase 4.
  CONSTRAINT store_id_tenant_uk UNIQUE (id, tenant_id)
);
-- Nombre unico por libreria entre las sucursales activas (una archivada libera el nombre).
CREATE UNIQUE INDEX store_tenant_name_active_uk ON store (tenant_id, lower(name)) WHERE status = 'ACTIVE';
CREATE TRIGGER store_set_updated_at BEFORE UPDATE ON store
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE store ENABLE ROW LEVEL SECURITY;
ALTER TABLE store FORCE ROW LEVEL SECURITY;
CREATE POLICY store_tenant_isolation ON store FOR ALL
  USING (tenant_id = app_current_tenant_id())
  WITH CHECK (tenant_id = app_current_tenant_id());

-- Sin DELETE: las sucursales se archivan (las ofertas y pedidos futuros pueden referenciarlas).
GRANT SELECT, INSERT, UPDATE ON store TO kitlisto_app;

-- ------------------------------------------------------------------ productos: categoria y marca
-- Los productos existentes quedan en OTROS; la categoria es obligatoria desde ahora.
ALTER TABLE product ADD COLUMN category varchar(16) NOT NULL DEFAULT 'OTROS';
ALTER TABLE product ADD CONSTRAINT product_category_chk CHECK (category IN (
  'CUADERNOS', 'PAPELERIA', 'ESCRITURA', 'ARTE', 'GEOMETRIA', 'LIBROS', 'HIGIENE', 'OTROS'));
ALTER TABLE product ADD COLUMN brand varchar(80);
ALTER TABLE product ADD CONSTRAINT product_brand_chk CHECK (brand IS NULL OR btrim(brand) <> '');
CREATE INDEX product_tenant_category_idx ON product (tenant_id, category, status);
