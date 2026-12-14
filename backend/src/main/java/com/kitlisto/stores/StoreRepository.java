package com.kitlisto.stores;

import com.kitlisto.shared.DataOrigin;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Acceso a store. Toda consulta filtra tambien por tenant_id (ademas de RLS). */
@Repository
class StoreRepository {

    private static final String COLUMNS =
            "id, name, address_line, city, province, pickup_notes, status, created_at, updated_at";

    private static final RowMapper<Store> MAPPER = (rs, n) -> new Store(
            rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address_line"), rs.getString("city"),
            Province.valueOf(rs.getString("province")), rs.getString("pickup_notes"), rs.getString("status"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;

    StoreRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Store insert(UUID tenantId, Store.Draft draft) {
        return jdbc.sql("INSERT INTO store (id, tenant_id, name, address_line, city, province, pickup_notes, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING " + COLUMNS)
                .param(UUID.randomUUID()).param(tenantId).param(draft.name()).param(draft.addressLine())
                .param(draft.city()).param(draft.province().name()).param(draft.pickupNotes())
                .param(DataOrigin.SYNTHETIC).query(MAPPER).single();
    }

    Optional<Store> findById(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM store WHERE id = ? AND tenant_id = ?" + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    Store update(UUID tenantId, UUID id, Store.Draft values) {
        return jdbc.sql("UPDATE store SET name = ?, address_line = ?, city = ?, province = ?, pickup_notes = ? "
                        + "WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(values.name()).param(values.addressLine()).param(values.city()).param(values.province().name())
                .param(values.pickupNotes()).param(id).param(tenantId).query(MAPPER).single();
    }

    void archive(UUID tenantId, UUID id) {
        jdbc.sql("UPDATE store SET status = ? WHERE id = ? AND tenant_id = ?")
                .param(Store.ARCHIVED).param(id).param(tenantId).update();
    }

    List<Store> list(UUID tenantId, boolean includeArchived) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM store WHERE tenant_id = ?"
                        + (includeArchived ? "" : " AND status = 'ACTIVE'") + " ORDER BY status, lower(name), id")
                .param(tenantId).query(MAPPER).list();
    }
}
