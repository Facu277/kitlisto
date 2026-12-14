package com.kitlisto.mappings;

import com.kitlisto.shared.DataOrigin;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

/** Acceso a product_mapping. Toda consulta filtra por tenant_id ademas de RLS. */
@Repository
class MappingRepository {

    static final String PRIMARY = "PRIMARY";
    static final String SUBSTITUTE = "SUBSTITUTE";

    record Row(int position, UUID productId, String role, int rank) {
    }

    private final JdbcClient jdbc;

    MappingRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Row> findByVersion(UUID tenantId, UUID versionId) {
        return jdbc.sql("SELECT item_position, product_id, role, rank FROM product_mapping "
                        + "WHERE tenant_id = ? AND list_version_id = ? ORDER BY item_position, rank")
                .param(tenantId).param(versionId)
                .query((rs, n) -> new Row(rs.getInt("item_position"), rs.getObject("product_id", UUID.class),
                        rs.getString("role"), rs.getInt("rank")))
                .list();
    }

    int deleteItem(UUID tenantId, UUID versionId, int position) {
        return jdbc.sql("DELETE FROM product_mapping WHERE tenant_id = ? AND list_version_id = ? AND item_position = ?")
                .param(tenantId).param(versionId).param(position).update();
    }

    void insert(UUID tenantId, UUID versionId, int position, UUID productId, String role, int rank) {
        jdbc.sql("INSERT INTO product_mapping (tenant_id, list_version_id, item_position, product_id, role, rank, "
                        + "data_origin) VALUES (?, ?, ?, ?, ?, ?, ?)")
                .param(tenantId).param(versionId).param(position).param(productId).param(role).param(rank)
                .param(DataOrigin.SYNTHETIC).update();
    }
}
