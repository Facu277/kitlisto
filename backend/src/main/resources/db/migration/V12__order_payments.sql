-- Fase 5b: sena y pago online simulados. El comprador paga al pedir (el pedido espera el pago con el stock
-- reservado, 10 minutos); aprobado, pasa a REQUESTED. Cancelar, rechazar o vencer un pedido pagado reembolsa todo
-- (reembolso simulado). Solo proveedor fake: no hay datos de tarjeta en ninguna tabla.

-- Montos del pedido calculados por el servidor: lo que se paga al pedir y el saldo en el local.
ALTER TABLE customer_order
  ADD COLUMN pay_now_amount   numeric(14,2) NOT NULL DEFAULT 0,
  ADD COLUMN pay_at_store_amount numeric(14,2);
-- Pedidos existentes (5a, pago en el local): todo se paga en el local. La tabla tiene RLS forzado, que tambien aplica
-- al duenio: sin desactivarlo, este UPDATE no veria ninguna fila. Se reactiva en la misma transaccion de la migracion.
ALTER TABLE customer_order NO FORCE ROW LEVEL SECURITY;
UPDATE customer_order SET pay_at_store_amount = total;
ALTER TABLE customer_order FORCE ROW LEVEL SECURITY;
ALTER TABLE customer_order
  ALTER COLUMN pay_at_store_amount SET NOT NULL,
  ADD CONSTRAINT customer_order_amounts_chk CHECK (
    pay_now_amount >= 0 AND pay_at_store_amount >= 0 AND pay_now_amount + pay_at_store_amount = total
    AND (payment_method = 'PAY_AT_STORE') = (pay_now_amount = 0)
    AND (payment_method <> 'ONLINE' OR pay_at_store_amount = 0));

-- Un registro por intento de cobro (un rechazo permite reintentar con otro intento).
CREATE TABLE order_payment (
  id                 uuid PRIMARY KEY DEFAULT gen_random_uuid(),
  tenant_id          uuid          NOT NULL,
  order_id           uuid          NOT NULL,
  kind               varchar(16)   NOT NULL,
  amount             numeric(14,2) NOT NULL,
  currency           char(3)       NOT NULL,
  idempotency_key    uuid          NOT NULL,
  provider_reference varchar(80)   NOT NULL,
  status             varchar(24)   NOT NULL,
  refunded_at        timestamptz,
  created_at         timestamptz   NOT NULL DEFAULT now(),
  updated_at         timestamptz   NOT NULL DEFAULT now(),
  data_origin        varchar(16)   NOT NULL,
  CONSTRAINT order_payment_order_fk FOREIGN KEY (order_id, tenant_id) REFERENCES customer_order (id, tenant_id),
  CONSTRAINT order_payment_kind_chk CHECK (kind IN ('DEPOSIT', 'ONLINE')),
  CONSTRAINT order_payment_amount_chk CHECK (amount > 0),
  CONSTRAINT order_payment_currency_chk CHECK (currency = 'ARS'),
  CONSTRAINT order_payment_status_chk CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'EXPIRED', 'REFUNDED_SIMULATED')),
  CONSTRAINT order_payment_refund_chk CHECK ((status = 'REFUNDED_SIMULATED') = (refunded_at IS NOT NULL)),
  CONSTRAINT order_payment_data_origin_chk CHECK (data_origin IN ('real', 'synthetic'))
);
CREATE UNIQUE INDEX order_payment_idempotency_uk ON order_payment (idempotency_key);
CREATE UNIQUE INDEX order_payment_reference_uk ON order_payment (provider_reference);
-- A lo sumo un pago vigente (pendiente o aprobado) por pedido.
CREATE UNIQUE INDEX order_payment_live_uk ON order_payment (order_id) WHERE status IN ('PENDING', 'APPROVED');
CREATE INDEX order_payment_order_idx ON order_payment (order_id, created_at);
CREATE TRIGGER order_payment_set_updated_at BEFORE UPDATE ON order_payment
  FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE order_payment ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_payment FORCE ROW LEVEL SECURITY;
CREATE POLICY order_payment_tenant_isolation ON order_payment FOR ALL
  USING (tenant_id = app_current_tenant_id()) WITH CHECK (tenant_id = app_current_tenant_id());
-- Modo enlace: solo los pagos del pedido de ese enlace (lectura).
CREATE POLICY order_payment_token_select ON order_payment FOR SELECT
  USING (app_order_token_hash() IS NOT NULL
         AND EXISTS (SELECT 1 FROM customer_order o WHERE o.id = order_id
                       AND o.access_token_hash = app_order_token_hash()));

-- Los pagos no se borran.
GRANT SELECT, INSERT, UPDATE ON order_payment TO kitlisto_app;

-- Mantenimiento: tambien ve los pedidos que esperan pago (vencen a los 10 minutos).
DROP POLICY customer_order_maintenance_select ON customer_order;
CREATE POLICY customer_order_maintenance_select ON customer_order FOR SELECT
  USING (app_is_maintenance()
         AND (status IN ('REQUESTED', 'AWAITING_DEPOSIT', 'AWAITING_ONLINE_PAYMENT')
              OR (closed_at IS NOT NULL AND anonymized_at IS NULL)));
CREATE INDEX customer_order_payment_expiry_idx ON customer_order (expires_at)
  WHERE status IN ('AWAITING_DEPOSIT', 'AWAITING_ONLINE_PAYMENT');
