-- Fase 4c: portal publico (sin login). Lectura anonima entre tenants SOLO en el modo marketplace: una transaccion
-- de solo lectura que fija app.marketplace = 'on' y deja vacios app.tenant_id y app.user_id. Las politicas nuevas
-- son solo de SELECT y se suman (OR) a las existentes; nada abre escritura. El backend ademas filtra la
-- visibilidad real (version vigente, vigencia, sucursal activa) en la consulta del portal.

CREATE FUNCTION app_is_marketplace() RETURNS boolean
  LANGUAGE sql STABLE SET search_path = pg_catalog, public
  AS $$ SELECT coalesce(current_setting('app.marketplace', true), '') = 'on'
               AND app_current_tenant_id() IS NULL AND app_current_user_id() IS NULL $$;
REVOKE ALL ON FUNCTION app_is_marketplace() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION app_is_marketplace() TO kitlisto_app;

-- Tenants verificados (nombre y slug de librerias e instituciones).
CREATE POLICY tenant_marketplace_select ON tenant FOR SELECT
  USING (app_is_marketplace() AND status = 'VERIFIED');

-- Estructura y listas publicadas de instituciones verificadas.
CREATE POLICY academic_year_marketplace_select ON academic_year FOR SELECT
  USING (app_is_marketplace() AND EXISTS (SELECT 1 FROM tenant t WHERE t.id = tenant_id AND t.status = 'VERIFIED'));
CREATE POLICY grade_marketplace_select ON grade FOR SELECT
  USING (app_is_marketplace() AND EXISTS (SELECT 1 FROM tenant t WHERE t.id = tenant_id AND t.status = 'VERIFIED'));
CREATE POLICY school_list_marketplace_select ON school_list FOR SELECT
  USING (app_is_marketplace() AND status = 'ACTIVE'
         AND EXISTS (SELECT 1 FROM tenant t WHERE t.id = tenant_id AND t.status = 'VERIFIED'));
CREATE POLICY school_list_version_marketplace_select ON school_list_version FOR SELECT
  USING (app_is_marketplace() AND status = 'PUBLISHED'
         AND EXISTS (SELECT 1 FROM tenant t WHERE t.id = tenant_id AND t.status = 'VERIFIED'));
CREATE POLICY school_list_item_marketplace_select ON school_list_item FOR SELECT
  USING (app_is_marketplace()
         AND EXISTS (SELECT 1 FROM school_list_version v WHERE v.id = version_id AND v.status = 'PUBLISHED'));

-- Ofertas publicadas o sin stock (nunca borradores, pausadas, vencidas ni archivadas) y sus lineas y sucursales.
CREATE POLICY offer_marketplace_select ON offer FOR SELECT
  USING (app_is_marketplace() AND status IN ('PUBLISHED', 'OUT_OF_STOCK'));
CREATE POLICY offer_item_marketplace_select ON offer_item FOR SELECT
  USING (app_is_marketplace()
         AND EXISTS (SELECT 1 FROM offer o WHERE o.id = offer_id AND o.status IN ('PUBLISHED', 'OUT_OF_STOCK')));
CREATE POLICY offer_store_marketplace_select ON offer_store FOR SELECT
  USING (app_is_marketplace()
         AND EXISTS (SELECT 1 FROM offer o WHERE o.id = offer_id AND o.status IN ('PUBLISHED', 'OUT_OF_STOCK')));
-- Sucursales activas (direccion de retiro: dato comercial publico de la libreria).
CREATE POLICY store_marketplace_select ON store FOR SELECT
  USING (app_is_marketplace() AND status = 'ACTIVE');

-- Sustitutos congelados al publicar ("puede reemplazarse por..."): nombre y marca de las otras opciones del
-- articulo. Asi el portal no necesita leer el catalogo vivo (product queda cerrado).
ALTER TABLE offer_item
  ADD COLUMN frozen_substitutes jsonb,
  ADD CONSTRAINT offer_item_frozen_substitutes_chk CHECK (
    frozen_substitutes IS NULL
    OR (frozen_sku IS NOT NULL AND jsonb_typeof(frozen_substitutes) = 'array'
        AND jsonb_array_length(frozen_substitutes) <= 6));
