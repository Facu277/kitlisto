-- Fase 3c: equivalencias entre articulos de una version publicada de lista escolar y productos de una libreria.
-- Por articulo y libreria: un producto principal (rank 0) y hasta 5 sustitutos ordenados (rank 1..5).
-- El articulo se identifica por (version, posicion): los items de una version publicada son inmutables (V5).

CREATE TABLE product_mapping (
  id              uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id       uuid         NOT NULL,
  tenant_kind     varchar(16)  NOT NULL DEFAULT 'BOOKSTORE',
  list_version_id uuid         NOT NULL,
  item_position   smallint     NOT NULL,
  product_id      uuid         NOT NULL,
  role            varchar(16)  NOT NULL,
  rank            smallint     NOT NULL,
  created_at      timestamptz  NOT NULL DEFAULT now(),
  data_origin     varchar(16)  NOT NULL,
  -- Solo librerias, y solo con productos propios (FK compuesta con el tenant).
  CONSTRAINT product_mapping_tenant_kind_chk CHECK (tenant_kind = 'BOOKSTORE'),
  CONSTRAINT product_mapping_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT product_mapping_product_fk FOREIGN KEY (product_id, tenant_id) REFERENCES product (id, tenant_id),
  -- El articulo pertenece a la institucion (otro tenant). La visibilidad (version publicada de una lista activa de
  -- una institucion verificada) la valida el servicio; la FK solo garantiza que el articulo exista.
  CONSTRAINT product_mapping_item_fk FOREIGN KEY (list_version_id, item_position)
    REFERENCES school_list_item (version_id, position),
  CONSTRAINT product_mapping_role_chk CHECK (
    (role = 'PRIMARY' AND rank = 0) OR (role = 'SUBSTITUTE' AND rank BETWEEN 1 AND 5)),
  CONSTRAINT product_mapping_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  -- Un solo producto por posicion de orden (un principal); un producto una sola vez por articulo.
  CONSTRAINT product_mapping_rank_uk UNIQUE (tenant_id, list_version_id, item_position, rank),
  CONSTRAINT product_mapping_product_uk UNIQUE (tenant_id, list_version_id, item_position, product_id)
);
-- Para saber que articulos usan un producto (Fase 4: aviso al archivar un producto vinculado).
CREATE INDEX product_mapping_product_idx ON product_mapping (tenant_id, product_id);

ALTER TABLE product_mapping ENABLE ROW LEVEL SECURITY;
ALTER TABLE product_mapping FORCE ROW LEVEL SECURITY;
CREATE POLICY product_mapping_tenant_isolation ON product_mapping FOR ALL
  USING (tenant_id = app_current_tenant_id())
  WITH CHECK (tenant_id = app_current_tenant_id());

-- Sin UPDATE: guardar un articulo reemplaza sus filas (DELETE + INSERT en una transaccion).
GRANT SELECT, INSERT, DELETE ON product_mapping TO kitlisto_app;
