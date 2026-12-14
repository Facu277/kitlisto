-- KitListo V5: instituciones (tenant de tipo INSTITUTION), estructura academica y listas escolares versionadas.
--
-- Decisiones:
-- * La institucion es un tenant mas (tenant.kind). Reutiliza sesion, membresias, contexto RLS y auditoria.
--   El tipo de tenant se impone en la base con FKs compuestas (tenant_id, tenant_kind) -> tenant (id, kind):
--   una membresia INSTITUTION_ADMIN solo apunta a instituciones, los roles de libreria solo a librerias,
--   los productos solo pertenecen a librerias y las listas solo a instituciones.
-- * Lectura publica controlada: con un usuario autenticado en el contexto (app.user_id) se pueden leer las
--   instituciones VERIFIED, su estructura academica, sus listas ACTIVE y las versiones PUBLISHED/SUPERSEDED con sus
--   items (es contenido destinado al marketplace). Los borradores solo los ve su institucion. Sin contexto: nada.
-- * Las versiones publicadas son inmutables (triggers): las ofertas de la Fase 4 referencian contenido congelado.
-- * SUBMITTED queda admitido para la revision de plataforma (Fase 6); en el MVP se publica directo si la
--   institucion esta VERIFIED. SUPERSEDED marca versiones publicadas anteriores (no vigentes, conservadas).

-- ---------------------------------------------------------------------------------------------------
-- tenant.kind (inmutable) y politica de lectura de instituciones verificadas.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE tenant ADD COLUMN kind varchar(16) NOT NULL DEFAULT 'BOOKSTORE';
ALTER TABLE tenant ADD CONSTRAINT tenant_kind_chk CHECK (kind IN ('BOOKSTORE', 'INSTITUTION'));
-- Destino de las FKs compuestas (tenant_id, tenant_kind).
ALTER TABLE tenant ADD CONSTRAINT tenant_id_kind_uk UNIQUE (id, kind);

CREATE FUNCTION forbid_tenant_kind_change() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF NEW.kind IS DISTINCT FROM OLD.kind THEN
    RAISE EXCEPTION 'tenant.kind es inmutable' USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION forbid_tenant_kind_change() FROM PUBLIC;
CREATE TRIGGER tenant_kind_immutable BEFORE UPDATE ON tenant
  FOR EACH ROW EXECUTE FUNCTION forbid_tenant_kind_change();

DROP POLICY tenant_select ON tenant;
CREATE POLICY tenant_select ON tenant FOR SELECT
  USING (id = app_current_tenant_id()
         OR id IN (SELECT m.tenant_id FROM tenant_membership m WHERE m.user_id = app_current_user_id())
         OR (kind = 'INSTITUTION' AND status = 'VERIFIED' AND app_current_user_id() IS NOT NULL));

-- ---------------------------------------------------------------------------------------------------
-- tenant_membership: rol coherente con el tipo de tenant.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE tenant_membership ADD COLUMN tenant_kind varchar(16) NOT NULL DEFAULT 'BOOKSTORE';
ALTER TABLE tenant_membership DROP CONSTRAINT tenant_membership_role_chk;
ALTER TABLE tenant_membership ADD CONSTRAINT tenant_membership_role_chk CHECK (
  (tenant_kind = 'BOOKSTORE' AND role IN ('BOOKSTORE_OWNER', 'BOOKSTORE_STAFF'))
  OR (tenant_kind = 'INSTITUTION' AND role = 'INSTITUTION_ADMIN'));
ALTER TABLE tenant_membership ADD CONSTRAINT tenant_membership_tenant_kind_fk
  FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind);

-- ---------------------------------------------------------------------------------------------------
-- product: solo librerias.
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE product ADD COLUMN tenant_kind varchar(16) NOT NULL DEFAULT 'BOOKSTORE';
ALTER TABLE product ADD CONSTRAINT product_tenant_kind_chk CHECK (tenant_kind = 'BOOKSTORE');
ALTER TABLE product ADD CONSTRAINT product_tenant_kind_fk
  FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind);

-- Lectura de datos de una institucion verificada por cualquier usuario autenticado (contenido de marketplace).
CREATE FUNCTION app_is_readable_institution(t uuid) RETURNS boolean
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT app_current_user_id() IS NOT NULL
               AND EXISTS (SELECT 1 FROM tenant x WHERE x.id = t AND x.kind = 'INSTITUTION' AND x.status = 'VERIFIED') $$;
REVOKE ALL ON FUNCTION app_is_readable_institution(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_is_readable_institution(uuid) TO kitlisto_app;

-- ---------------------------------------------------------------------------------------------------
-- Estructura academica.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE academic_year (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid        NOT NULL,
  tenant_kind varchar(16) NOT NULL DEFAULT 'INSTITUTION',
  year        smallint    NOT NULL,
  created_at  timestamptz NOT NULL DEFAULT now(),
  updated_at  timestamptz NOT NULL DEFAULT now(),
  data_origin varchar(16) NOT NULL,
  CONSTRAINT academic_year_tenant_kind_chk CHECK (tenant_kind = 'INSTITUTION'),
  CONSTRAINT academic_year_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT academic_year_year_chk CHECK (year BETWEEN 2000 AND 2100),
  CONSTRAINT academic_year_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT academic_year_tenant_year_uk UNIQUE (tenant_id, year),
  CONSTRAINT academic_year_id_tenant_uk UNIQUE (id, tenant_id)
);
CREATE TRIGGER academic_year_set_updated_at BEFORE UPDATE ON academic_year
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE grade (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid        NOT NULL,
  tenant_kind varchar(16) NOT NULL DEFAULT 'INSTITUTION',
  level       varchar(16) NOT NULL,
  name        varchar(60) NOT NULL,
  sort_order  smallint    NOT NULL DEFAULT 0,
  created_at  timestamptz NOT NULL DEFAULT now(),
  updated_at  timestamptz NOT NULL DEFAULT now(),
  data_origin varchar(16) NOT NULL,
  CONSTRAINT grade_tenant_kind_chk CHECK (tenant_kind = 'INSTITUTION'),
  CONSTRAINT grade_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  CONSTRAINT grade_level_chk CHECK (level IN ('INICIAL', 'PRIMARIO')),
  CONSTRAINT grade_name_chk CHECK (btrim(name) <> ''),
  CONSTRAINT grade_sort_order_chk CHECK (sort_order BETWEEN 0 AND 999),
  CONSTRAINT grade_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT grade_id_tenant_uk UNIQUE (id, tenant_id)
);
CREATE UNIQUE INDEX grade_tenant_level_name_uk ON grade (tenant_id, level, lower(name));
CREATE TRIGGER grade_set_updated_at BEFORE UPDATE ON grade
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- ---------------------------------------------------------------------------------------------------
-- Listas escolares: identidad (institucion + ciclo + grado + division opcional) y versiones.
-- ---------------------------------------------------------------------------------------------------
CREATE TABLE school_list (
  id               uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id        uuid        NOT NULL,
  tenant_kind      varchar(16) NOT NULL DEFAULT 'INSTITUTION',
  academic_year_id uuid        NOT NULL,
  grade_id         uuid        NOT NULL,
  division         varchar(40),
  status           varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_at       timestamptz NOT NULL DEFAULT now(),
  updated_at       timestamptz NOT NULL DEFAULT now(),
  data_origin      varchar(16) NOT NULL,
  CONSTRAINT school_list_tenant_kind_chk CHECK (tenant_kind = 'INSTITUTION'),
  CONSTRAINT school_list_tenant_fk FOREIGN KEY (tenant_id, tenant_kind) REFERENCES tenant (id, kind),
  -- Ciclo y grado de la MISMA institucion.
  CONSTRAINT school_list_year_fk FOREIGN KEY (academic_year_id, tenant_id) REFERENCES academic_year (id, tenant_id),
  CONSTRAINT school_list_grade_fk FOREIGN KEY (grade_id, tenant_id) REFERENCES grade (id, tenant_id),
  CONSTRAINT school_list_division_chk CHECK (division IS NULL OR btrim(division) <> ''),
  CONSTRAINT school_list_status_chk CHECK (status IN ('ACTIVE', 'SUSPENDED', 'ARCHIVED')),
  CONSTRAINT school_list_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT school_list_id_tenant_uk UNIQUE (id, tenant_id)
);
-- Una lista vigente (no archivada) por institucion, ciclo, grado y division (sin division = una por grado).
CREATE UNIQUE INDEX school_list_identity_uk ON school_list (tenant_id, academic_year_id, grade_id, lower(coalesce(division, '')))
  WHERE status <> 'ARCHIVED';
CREATE INDEX school_list_tenant_status_idx ON school_list (tenant_id, status);
CREATE TRIGGER school_list_set_updated_at BEFORE UPDATE ON school_list
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE school_list_version (
  id             uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id      uuid        NOT NULL,
  list_id        uuid        NOT NULL,
  version_number integer     NOT NULL,
  status         varchar(16) NOT NULL DEFAULT 'DRAFT',
  revision       integer     NOT NULL DEFAULT 0,
  published_at   timestamptz,
  published_by   uuid REFERENCES app_user (id),
  created_at     timestamptz NOT NULL DEFAULT now(),
  updated_at     timestamptz NOT NULL DEFAULT now(),
  data_origin    varchar(16) NOT NULL,
  CONSTRAINT school_list_version_list_fk FOREIGN KEY (list_id, tenant_id) REFERENCES school_list (id, tenant_id),
  CONSTRAINT school_list_version_number_chk CHECK (version_number >= 1),
  CONSTRAINT school_list_version_status_chk CHECK (status IN ('DRAFT', 'SUBMITTED', 'PUBLISHED', 'SUPERSEDED')),
  CONSTRAINT school_list_version_revision_chk CHECK (revision >= 0),
  CONSTRAINT school_list_version_published_chk CHECK ((status IN ('PUBLISHED', 'SUPERSEDED')) = (published_at IS NOT NULL)),
  CONSTRAINT school_list_version_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT school_list_version_number_uk UNIQUE (list_id, version_number),
  CONSTRAINT school_list_version_id_tenant_uk UNIQUE (id, tenant_id)
);
-- Como maximo un borrador (o enviado) y una version vigente por lista.
CREATE UNIQUE INDEX school_list_version_one_draft_uk ON school_list_version (list_id) WHERE status IN ('DRAFT', 'SUBMITTED');
CREATE UNIQUE INDEX school_list_version_one_published_uk ON school_list_version (list_id) WHERE status = 'PUBLISHED';
CREATE INDEX school_list_version_status_idx ON school_list_version (status);
CREATE TRIGGER school_list_version_set_updated_at BEFORE UPDATE ON school_list_version
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Versiones publicadas inmutables: solo se admite PUBLISHED -> SUPERSEDED sin otros cambios.
CREATE FUNCTION school_list_version_guard() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'school_list_version no se elimina' USING ERRCODE = 'insufficient_privilege';
  END IF;
  IF NEW.id <> OLD.id OR NEW.tenant_id <> OLD.tenant_id OR NEW.list_id <> OLD.list_id
     OR NEW.version_number <> OLD.version_number THEN
    RAISE EXCEPTION 'identidad de version inmutable' USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  IF OLD.status = 'SUPERSEDED' THEN
    RAISE EXCEPTION 'version reemplazada inmutable' USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  IF OLD.status = 'PUBLISHED' AND NOT (NEW.status = 'SUPERSEDED' AND NEW.revision = OLD.revision
       AND NEW.published_at = OLD.published_at AND NEW.published_by IS NOT DISTINCT FROM OLD.published_by) THEN
    RAISE EXCEPTION 'version publicada inmutable' USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  IF OLD.status IN ('DRAFT', 'SUBMITTED') AND NEW.status = 'SUPERSEDED' THEN
    RAISE EXCEPTION 'un borrador no puede reemplazarse' USING ERRCODE = 'integrity_constraint_violation';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION school_list_version_guard() FROM PUBLIC;
CREATE TRIGGER school_list_version_immutable BEFORE UPDATE OR DELETE ON school_list_version
  FOR EACH ROW EXECUTE FUNCTION school_list_version_guard();

CREATE TABLE school_list_item (
  id          uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id   uuid         NOT NULL,
  version_id  uuid         NOT NULL,
  position    smallint     NOT NULL,
  category    varchar(24)  NOT NULL,
  description varchar(300) NOT NULL,
  quantity    smallint     NOT NULL,
  mandatory   boolean      NOT NULL,
  notes       varchar(500),
  created_at  timestamptz  NOT NULL DEFAULT now(),
  data_origin varchar(16)  NOT NULL,
  CONSTRAINT school_list_item_version_fk FOREIGN KEY (version_id, tenant_id) REFERENCES school_list_version (id, tenant_id),
  CONSTRAINT school_list_item_position_chk CHECK (position BETWEEN 1 AND 500),
  CONSTRAINT school_list_item_category_chk CHECK (category IN
    ('CUADERNOS', 'PAPELERIA', 'ESCRITURA', 'ARTE', 'GEOMETRIA', 'LIBROS', 'HIGIENE', 'OTROS')),
  CONSTRAINT school_list_item_description_chk CHECK (btrim(description) <> ''),
  CONSTRAINT school_list_item_quantity_chk CHECK (quantity BETWEEN 1 AND 999),
  CONSTRAINT school_list_item_notes_chk CHECK (notes IS NULL OR btrim(notes) <> ''),
  CONSTRAINT school_list_item_data_origin_chk CHECK (data_origin IN ('real', 'synthetic')),
  CONSTRAINT school_list_item_position_uk UNIQUE (version_id, position)
);

-- Los items solo cambian mientras su version es borrador.
CREATE FUNCTION school_list_item_guard() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
DECLARE
  v_status varchar(16);
BEGIN
  IF TG_OP IN ('UPDATE', 'DELETE') THEN
    SELECT status INTO v_status FROM school_list_version WHERE id = OLD.version_id;
    IF v_status IS DISTINCT FROM 'DRAFT' THEN
      RAISE EXCEPTION 'items de una version no borrador son inmutables' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
  END IF;
  IF TG_OP IN ('INSERT', 'UPDATE') THEN
    SELECT status INTO v_status FROM school_list_version WHERE id = NEW.version_id;
    IF v_status IS DISTINCT FROM 'DRAFT' THEN
      RAISE EXCEPTION 'items de una version no borrador son inmutables' USING ERRCODE = 'integrity_constraint_violation';
    END IF;
  END IF;
  IF TG_OP = 'DELETE' THEN
    RETURN OLD;
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION school_list_item_guard() FROM PUBLIC;
CREATE TRIGGER school_list_item_draft_only BEFORE INSERT OR UPDATE OR DELETE ON school_list_item
  FOR EACH ROW EXECUTE FUNCTION school_list_item_guard();
CREATE TRIGGER school_list_item_no_truncate BEFORE TRUNCATE ON school_list_item
  FOR EACH STATEMENT EXECUTE FUNCTION forbid_update_delete();

-- ---------------------------------------------------------------------------------------------------
-- RLS
-- ---------------------------------------------------------------------------------------------------
ALTER TABLE academic_year ENABLE ROW LEVEL SECURITY;
ALTER TABLE academic_year FORCE ROW LEVEL SECURITY;
CREATE POLICY academic_year_select ON academic_year FOR SELECT
  USING (tenant_id = app_current_tenant_id() OR app_is_readable_institution(tenant_id));
CREATE POLICY academic_year_insert ON academic_year FOR INSERT WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY academic_year_update ON academic_year FOR UPDATE
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE grade ENABLE ROW LEVEL SECURITY;
ALTER TABLE grade FORCE ROW LEVEL SECURITY;
CREATE POLICY grade_select ON grade FOR SELECT
  USING (tenant_id = app_current_tenant_id() OR app_is_readable_institution(tenant_id));
CREATE POLICY grade_insert ON grade FOR INSERT WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY grade_update ON grade FOR UPDATE
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE school_list ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_list FORCE ROW LEVEL SECURITY;
CREATE POLICY school_list_select ON school_list FOR SELECT
  USING (tenant_id = app_current_tenant_id() OR (status = 'ACTIVE' AND app_is_readable_institution(tenant_id)));
CREATE POLICY school_list_insert ON school_list FOR INSERT WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY school_list_update ON school_list FOR UPDATE
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE school_list_version ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_list_version FORCE ROW LEVEL SECURITY;
CREATE POLICY school_list_version_select ON school_list_version FOR SELECT
  USING (tenant_id = app_current_tenant_id()
         OR (status IN ('PUBLISHED', 'SUPERSEDED') AND app_is_readable_institution(tenant_id)));
CREATE POLICY school_list_version_insert ON school_list_version FOR INSERT WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY school_list_version_update ON school_list_version FOR UPDATE
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());

ALTER TABLE school_list_item ENABLE ROW LEVEL SECURITY;
ALTER TABLE school_list_item FORCE ROW LEVEL SECURITY;
CREATE POLICY school_list_item_select ON school_list_item FOR SELECT
  USING (tenant_id = app_current_tenant_id()
         OR (app_is_readable_institution(tenant_id)
             AND EXISTS (SELECT 1 FROM school_list_version v
                          WHERE v.id = version_id AND v.status IN ('PUBLISHED', 'SUPERSEDED'))));
CREATE POLICY school_list_item_insert ON school_list_item FOR INSERT WITH CHECK (tenant_id = app_current_tenant_id());
CREATE POLICY school_list_item_delete ON school_list_item FOR DELETE USING (tenant_id = app_current_tenant_id());

-- ---------------------------------------------------------------------------------------------------
-- GRANTs minimos. Sin DELETE salvo items de borrador (reemplazo completo); nada se trunca.
-- ---------------------------------------------------------------------------------------------------
GRANT SELECT, INSERT, UPDATE ON academic_year TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE ON grade TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE ON school_list TO kitlisto_app;
GRANT SELECT, INSERT, UPDATE ON school_list_version TO kitlisto_app;
GRANT SELECT, INSERT, DELETE ON school_list_item TO kitlisto_app;
