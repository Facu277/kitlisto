package com.kitlisto.offers;

import com.kitlisto.offers.OfferModels.Deposit;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.offers.OfferModels.Line;
import com.kitlisto.offers.OfferModels.Offer;
import com.kitlisto.offers.OfferModels.Settings;
import com.kitlisto.offers.OfferModels.Substitute;
import com.kitlisto.catalog.ProductLookup.ProductSummary;
import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.SupplyCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Acceso a offer, offer_item y offer_store. Toda consulta filtra por tenant_id ademas de RLS. */
@Repository
class OfferRepository {

    private static final String COLUMNS = "id, list_version_id, title, description, status, price, currency, "
            + "available_kits, valid_from, valid_until, pay_at_store, deposit_type, deposit_value, pay_online, revision, "
            + "created_at, updated_at, paused_reason, published_at";

    private static final RowMapper<Offer> MAPPER = (rs, n) -> {
        String depositType = rs.getString("deposit_type");
        return new Offer(rs.getObject("id", UUID.class), rs.getObject("list_version_id", UUID.class),
                rs.getString("title"), rs.getString("description"), rs.getString("status"), rs.getBigDecimal("price"),
                rs.getString("currency").strip(), rs.getInt("available_kits"), date(rs.getDate("valid_from")),
                date(rs.getDate("valid_until")), rs.getBoolean("pay_at_store"),
                depositType == null ? null : new Deposit(DepositType.valueOf(depositType), rs.getBigDecimal("deposit_value")),
                rs.getBoolean("pay_online"), rs.getInt("revision"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant(), rs.getString("paused_reason"),
                instant(rs.getObject("published_at", OffsetDateTime.class)));
    };

    private final JdbcClient jdbc;

    OfferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static LocalDate date(Date value) {
        return value == null ? null : value.toLocalDate();
    }

    Offer insert(UUID tenantId, UUID listVersionId, String title) {
        return jdbc.sql("INSERT INTO offer (tenant_id, list_version_id, title, data_origin) VALUES (?, ?, ?, ?) RETURNING "
                        + COLUMNS)
                .param(tenantId).param(listVersionId).param(title).param(DataOrigin.SYNTHETIC).query(MAPPER).single();
    }

    Optional<Offer> findById(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM offer WHERE id = ? AND tenant_id = ?" + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    List<Offer> list(UUID tenantId, String status, UUID listVersionId, int limit, long offset) {
        Where where = where(tenantId, status, listVersionId);
        where.params.add(limit);
        where.params.add(offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM offer WHERE " + where.sql + " ORDER BY updated_at DESC, id LIMIT ? OFFSET ?")
                .params(where.params).query(MAPPER).list();
    }

    long count(UUID tenantId, String status, UUID listVersionId) {
        Where where = where(tenantId, status, listVersionId);
        return jdbc.sql("SELECT count(*) FROM offer WHERE " + where.sql).params(where.params).query(Long.class).single();
    }

    private record Where(String sql, List<Object> params) {
    }

    private static Where where(UUID tenantId, String status, UUID listVersionId) {
        StringBuilder sql = new StringBuilder("tenant_id = ?");
        List<Object> params = new ArrayList<>(List.of(tenantId));
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status);
        }
        if (listVersionId != null) {
            sql.append(" AND list_version_id = ?");
            params.add(listVersionId);
        }
        return new Where(sql.toString(), params);
    }

    Offer updateSettings(UUID tenantId, UUID id, Settings s) {
        return jdbc.sql("UPDATE offer SET title = ?, description = ?, price = ?, valid_from = ?, valid_until = ?, "
                        + "pay_at_store = ?, deposit_type = ?, deposit_value = ?, pay_online = ?, revision = revision + 1 "
                        + "WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(s.title()).param(s.description()).param(s.price()).param(s.validFrom()).param(s.validUntil())
                .param(s.payAtStore()).param(s.deposit() == null ? null : s.deposit().type().name())
                .param(s.deposit() == null ? null : s.deposit().value()).param(s.payOnline())
                .param(id).param(tenantId).query(MAPPER).single();
    }

    Offer bumpRevision(UUID tenantId, UUID id) {
        return jdbc.sql("UPDATE offer SET revision = revision + 1 WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(id).param(tenantId).query(MAPPER).single();
    }

    List<Line> lines(UUID tenantId, UUID offerId) {
        return jdbc.sql("SELECT item_position, product_id, quantity FROM offer_item WHERE tenant_id = ? AND offer_id = ? "
                        + "ORDER BY item_position")
                .param(tenantId).param(offerId)
                .query((rs, n) -> new Line(rs.getInt("item_position"), rs.getObject("product_id", UUID.class),
                        rs.getInt("quantity")))
                .list();
    }

    int countLines(UUID tenantId, UUID offerId) {
        return jdbc.sql("SELECT count(*) FROM offer_item WHERE tenant_id = ? AND offer_id = ?")
                .param(tenantId).param(offerId).query(Integer.class).single();
    }

    void replaceLines(UUID tenantId, Offer offer, List<Line> lines) {
        replaceLines(tenantId, offer, lines, Map.of(), Map.of());
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Reemplaza las lineas; con {@code frozen} (por id de producto) guarda ademas la copia del producto. Sin UPDATE
     * sobre offer_item: congelar al publicar tambien reescribe las lineas.
     */
    void replaceLines(UUID tenantId, Offer offer, List<Line> lines, Map<UUID, ProductSummary> frozen,
                      Map<Integer, List<Substitute>> substitutes) {
        jdbc.sql("DELETE FROM offer_item WHERE tenant_id = ? AND offer_id = ?").param(tenantId).param(offer.id()).update();
        for (Line line : lines) {
            ProductSummary p = frozen.get(line.productId());
            jdbc.sql("INSERT INTO offer_item (tenant_id, offer_id, list_version_id, item_position, product_id, quantity, "
                            + "frozen_sku, frozen_name, frozen_category, frozen_brand, frozen_unit_price, "
                            + "frozen_substitutes, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)")
                    .param(tenantId).param(offer.id()).param(offer.listVersionId()).param(line.position())
                    .param(line.productId()).param(line.quantity())
                    .param(p == null ? null : p.sku()).param(p == null ? null : p.name())
                    .param(p == null ? null : p.category().name()).param(p == null ? null : p.brand())
                    .param(p == null ? null : p.price())
                    .param(p == null || !substitutes.containsKey(line.position()) ? null
                            : JSON.writeValueAsString(substitutes.get(line.position())))
                    .param(DataOrigin.SYNTHETIC).update();
        }
    }

    /** Copias congeladas por posicion (solo lineas publicadas). El estado es el del momento de publicar: ACTIVE. */
    Map<Integer, ProductSummary> frozenProducts(UUID tenantId, UUID offerId, String currency) {
        Map<Integer, ProductSummary> frozen = new HashMap<>();
        jdbc.sql("SELECT item_position, product_id, frozen_sku, frozen_name, frozen_category, frozen_brand, "
                        + "frozen_unit_price FROM offer_item WHERE tenant_id = ? AND offer_id = ? AND frozen_sku IS NOT NULL")
                .param(tenantId).param(offerId)
                .query((rs, n) -> frozen.put(rs.getInt("item_position"), new ProductSummary(
                        rs.getObject("product_id", UUID.class), rs.getString("frozen_sku"), rs.getString("frozen_name"),
                        SupplyCategory.valueOf(rs.getString("frozen_category")), rs.getString("frozen_brand"),
                        rs.getBigDecimal("frozen_unit_price"), currency, "ACTIVE")))
                .list();
        return frozen;
    }

    /** Cambia estado y motivo de pausa; {@code publishedAt} no nulo lo actualiza (publicar). Incrementa la revision. */
    /** Candado por tenant del limite del plan (el mismo que toma el trigger enforce_offer_plan_limit). */
    void lockPlanLimit(UUID tenantId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended('offer_plan_limit:' || ?::text, 0))")
                .param(tenantId).query((rs, n) -> 1).list();
    }

    /** Ofertas visibles en el portal (publicadas o sin stock). */
    int countVisible(UUID tenantId) {
        return jdbc.sql("SELECT count(*) FROM offer WHERE tenant_id = ? AND status IN ('PUBLISHED', 'OUT_OF_STOCK')")
                .param(tenantId).query(Integer.class).single();
    }

    Offer changeStatus(UUID tenantId, UUID id, String status, String pausedReason, Instant publishedAt) {
        return jdbc.sql("UPDATE offer SET status = ?, paused_reason = ?, published_at = COALESCE(?, published_at), "
                        + "revision = revision + 1 WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(status).param(pausedReason)
                .param(publishedAt == null ? null : OffsetDateTime.ofInstant(publishedAt, java.time.ZoneOffset.UTC))
                .param(id).param(tenantId).query(MAPPER).single();
    }

    /** Fija el stock (y el estado que corresponda) sin tocar la revision: no choca con las ediciones abiertas. */
    Offer updateStock(UUID tenantId, UUID id, int availableKits, String status) {
        return jdbc.sql("UPDATE offer SET available_kits = ?, status = ? WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(availableKits).param(status).param(id).param(tenantId).query(MAPPER).single();
    }

    Offer updateValidUntil(UUID tenantId, UUID id, LocalDate validUntil, String status) {
        return jdbc.sql("UPDATE offer SET valid_until = ?, status = ?, revision = revision + 1 WHERE id = ? AND tenant_id = ? "
                        + "RETURNING " + COLUMNS)
                .param(validUntil).param(status).param(id).param(tenantId).query(MAPPER).single();
    }

    /** Ofertas cuyo estado puede cambiar solo (lista nueva u oculta, vencimiento). Sin bloqueo: se relee al cambiar. */
    List<Offer> live(UUID tenantId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM offer WHERE tenant_id = ? AND status IN ('PUBLISHED', 'OUT_OF_STOCK', "
                        + "'EXPIRED')")
                .param(tenantId).query(MAPPER).list();
    }

    /** Si la sucursal esta asociada a la oferta y activa. */
    boolean activeStoreOfOffer(UUID tenantId, UUID offerId, UUID storeId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM offer_store os JOIN store s ON s.id = os.store_id "
                        + "AND s.tenant_id = os.tenant_id WHERE os.tenant_id = ? AND os.offer_id = ? AND os.store_id = ? "
                        + "AND s.status = 'ACTIVE')")
                .param(tenantId).param(offerId).param(storeId).query(Boolean.class).single();
    }

    List<UUID> storeIds(UUID tenantId, UUID offerId) {
        return jdbc.sql("SELECT store_id FROM offer_store WHERE tenant_id = ? AND offer_id = ? ORDER BY created_at, store_id")
                .param(tenantId).param(offerId).query(UUID.class).list();
    }

    void replaceStores(UUID tenantId, UUID offerId, List<UUID> storeIds) {
        jdbc.sql("DELETE FROM offer_store WHERE tenant_id = ? AND offer_id = ?").param(tenantId).param(offerId).update();
        for (UUID storeId : storeIds) {
            jdbc.sql("INSERT INTO offer_store (offer_id, tenant_id, store_id, data_origin) VALUES (?, ?, ?, ?)")
                    .param(offerId).param(tenantId).param(storeId).param(DataOrigin.SYNTHETIC).update();
        }
    }
}
