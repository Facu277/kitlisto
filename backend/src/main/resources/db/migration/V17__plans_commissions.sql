-- Fase 6c: planes simulados (sin cobros) y comision simulada.
-- * BASICO: hasta 5 ofertas visibles (PUBLISHED u OUT_OF_STOCK) y sin pago online. PRO: sin limite y con pago online.
-- * Solo el admin de plataforma cambia el plan. Al pasar a BASICO las ofertas ya visibles siguen; no se publica otra
--   hasta bajar del limite y el pago online se corta para pedidos nuevos.
-- * Comision simulada: solo pagos ONLINE aprobados; tasa y monto quedan fijados en el pago al aprobarse.

ALTER TABLE tenant ADD COLUMN plan varchar(16) NOT NULL DEFAULT 'BASICO',
  ADD CONSTRAINT tenant_plan_chk CHECK (plan IN ('BASICO', 'PRO'));

-- El plan solo lo cambia el admin de plataforma (la app tiene UPDATE sobre su propio tenant). Al crear, un plan
-- distinto del basico solo para datos sinteticos (seed de demo) o desde el modo admin.
CREATE FUNCTION guard_tenant_plan() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF current_setting('is_superuser') = 'on' OR app_is_platform_admin() THEN
    RETURN NEW;
  END IF;
  IF TG_OP = 'INSERT' THEN
    IF NEW.plan <> 'BASICO' AND NEW.data_origin <> 'synthetic' THEN
      RAISE EXCEPTION 'tenant.plan solo lo asigna un admin de plataforma' USING ERRCODE = 'insufficient_privilege';
    END IF;
  ELSIF NEW.plan IS DISTINCT FROM OLD.plan THEN
    RAISE EXCEPTION 'tenant.plan solo lo cambia un admin de plataforma' USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION guard_tenant_plan() FROM PUBLIC;
CREATE TRIGGER tenant_plan_guard BEFORE INSERT OR UPDATE OF plan ON tenant
  FOR EACH ROW EXECUTE FUNCTION guard_tenant_plan();

-- Limite de ofertas visibles del plan BASICO (respaldo del chequeo del servicio; mismo candado por tenant, sin carrera).
-- El limite (5) coincide con TenantPlan.BASICO en el backend; una prueba lo verifica.
CREATE FUNCTION enforce_offer_plan_limit() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF NEW.status IN ('PUBLISHED', 'OUT_OF_STOCK')
     AND (TG_OP = 'INSERT' OR OLD.status NOT IN ('PUBLISHED', 'OUT_OF_STOCK')) THEN
    PERFORM pg_advisory_xact_lock(hashtextextended('offer_plan_limit:' || NEW.tenant_id::text, 0));
    IF coalesce((SELECT t.plan FROM tenant t WHERE t.id = NEW.tenant_id), 'BASICO') = 'BASICO'
       AND (SELECT count(*) FROM offer o WHERE o.tenant_id = NEW.tenant_id AND o.id <> NEW.id
              AND o.status IN ('PUBLISHED', 'OUT_OF_STOCK')) >= 5 THEN
      RAISE EXCEPTION 'plan_limit_reached: el plan BASICO admite hasta 5 ofertas publicadas'
        USING ERRCODE = 'check_violation';
    END IF;
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION enforce_offer_plan_limit() FROM PUBLIC;
CREATE TRIGGER offer_plan_limit BEFORE INSERT OR UPDATE OF status ON offer
  FOR EACH ROW EXECUTE FUNCTION enforce_offer_plan_limit();

-- Pedidos con pago online solo en librerias PRO (respaldo del chequeo del servicio).
CREATE FUNCTION enforce_online_payment_plan() RETURNS trigger LANGUAGE plpgsql SET search_path = pg_catalog, public AS $$
BEGIN
  IF NEW.payment_method = 'ONLINE'
     AND coalesce((SELECT t.plan FROM tenant t WHERE t.id = NEW.tenant_id), 'BASICO') <> 'PRO' THEN
    RAISE EXCEPTION 'el pago online requiere el plan PRO' USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END $$;
REVOKE ALL ON FUNCTION enforce_online_payment_plan() FROM PUBLIC;
CREATE TRIGGER customer_order_online_plan BEFORE INSERT ON customer_order
  FOR EACH ROW EXECUTE FUNCTION enforce_online_payment_plan();

-- Comision simulada fijada al aprobarse un pago online.
ALTER TABLE order_payment
  ADD COLUMN approved_at       timestamptz,
  ADD COLUMN commission_rate   numeric(5,2),
  ADD COLUMN commission_amount numeric(14,2),
  ADD CONSTRAINT order_payment_commission_chk CHECK (
    (commission_rate IS NULL AND commission_amount IS NULL)
    OR (kind = 'ONLINE' AND approved_at IS NOT NULL AND commission_rate BETWEEN 0 AND 100
        AND commission_amount >= 0 AND commission_amount <= amount));
CREATE INDEX order_payment_commission_idx ON order_payment (approved_at) WHERE commission_rate IS NOT NULL;

-- Reporte del admin: solo pagos con comision (montos y fechas; el pedido y el comprador no son visibles).
CREATE POLICY order_payment_admin_select ON order_payment FOR SELECT
  USING (app_is_platform_admin() AND commission_rate IS NOT NULL);
