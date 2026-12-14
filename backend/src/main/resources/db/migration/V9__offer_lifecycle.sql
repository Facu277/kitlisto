-- Fase 4b: ciclo de vida de las ofertas, stock manual y congelado del kit al publicar.

-- Motivo de la pausa: manual, o automatica porque la lista tiene una version nueva o dejo de estar visible.
ALTER TABLE offer
  ADD COLUMN paused_reason varchar(24),
  ADD COLUMN published_at  timestamptz,
  ADD CONSTRAINT offer_paused_reason_chk CHECK (
    (status = 'PAUSED' AND paused_reason IN ('MANUAL', 'LIST_CHANGED', 'LIST_UNAVAILABLE'))
    OR (status <> 'PAUSED' AND paused_reason IS NULL)),
  -- Salvo borrador (o borrador archivado sin publicar), la oferta ya fue publicada al menos una vez.
  ADD CONSTRAINT offer_published_at_chk CHECK (status IN ('DRAFT', 'ARCHIVED') OR published_at IS NOT NULL);

-- Copia del producto al publicar: la oferta publicada no cambia si despues cambia el catalogo.
-- Nulas mientras la linea no se publico (borrador o pausa editada); todas o ninguna.
ALTER TABLE offer_item
  ADD COLUMN frozen_sku        varchar(64),
  ADD COLUMN frozen_name       varchar(200),
  ADD COLUMN frozen_category   varchar(32),
  ADD COLUMN frozen_brand      varchar(100),
  ADD COLUMN frozen_unit_price numeric(14,2),
  ADD CONSTRAINT offer_item_frozen_chk CHECK (
    (frozen_sku IS NULL AND frozen_name IS NULL AND frozen_category IS NULL AND frozen_brand IS NULL
       AND frozen_unit_price IS NULL)
    OR (frozen_sku IS NOT NULL AND frozen_name IS NOT NULL AND frozen_category IS NOT NULL
       AND frozen_unit_price >= 0));
