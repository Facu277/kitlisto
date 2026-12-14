package com.kitlisto.offers;

import com.kitlisto.offers.OfferModels.Deposit;
import com.kitlisto.offers.OfferModels.DepositType;
import com.kitlisto.offers.OfferModels.Line;
import com.kitlisto.offers.OfferModels.Offer;
import com.kitlisto.offers.OfferModels.Settings;
import com.kitlisto.shared.DataOrigin;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Date;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Acceso a offer, offer_item y offer_store. Toda consulta filtra por tenant_id ademas de RLS. */
@Repository
class OfferRepository {

    private static final String COLUMNS = "id, list_version_id, title, description, status, price, currency, "
            + "available_kits, valid_from, valid_until, pay_at_store, deposit_type, deposit_value, pay_online, revision, "
            + "created_at, updated_at";

    private static final RowMapper<Offer> MAPPER = (rs, n) -> {
        String depositType = rs.getString("deposit_type");
        return new Offer(rs.getObject("id", UUID.class), rs.getObject("list_version_id", UUID.class),
                rs.getString("title"), rs.getString("description"), rs.getString("status"), rs.getBigDecimal("price"),
                rs.getString("currency").strip(), rs.getInt("available_kits"), date(rs.getDate("valid_from")),
                date(rs.getDate("valid_until")), rs.getBoolean("pay_at_store"),
                depositType == null ? null : new Deposit(DepositType.valueOf(depositType), rs.getBigDecimal("deposit_value")),
                rs.getBoolean("pay_online"), rs.getInt("revision"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    };

    private final JdbcClient jdbc;

    OfferRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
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
        jdbc.sql("DELETE FROM offer_item WHERE tenant_id = ? AND offer_id = ?").param(tenantId).param(offer.id()).update();
        for (Line line : lines) {
            jdbc.sql("INSERT INTO offer_item (tenant_id, offer_id, list_version_id, item_position, product_id, quantity, "
                            + "data_origin) VALUES (?, ?, ?, ?, ?, ?, ?)")
                    .param(tenantId).param(offer.id()).param(offer.listVersionId()).param(line.position())
                    .param(line.productId()).param(line.quantity()).param(DataOrigin.SYNTHETIC).update();
        }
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
