package com.kitlisto.catalog.product;

import com.kitlisto.shared.DataOrigin;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Acceso a product. Toda consulta filtra tambien por tenant_id (ademas de RLS): doble barrera. Debe invocarse dentro
 * de un caso de uso {@code @TenantTransactional}.
 */
@Repository
class ProductRepository {

    private static final String COLUMNS =
            "id, sku, name, description, price, currency, status, created_at, updated_at";

    private static final RowMapper<Product> MAPPER = (rs, n) -> new Product(
            rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"), rs.getString("description"),
            rs.getBigDecimal("price"), rs.getString("currency").strip(), rs.getString("status"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;

    ProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Product insert(UUID tenantId, String sku, String name, String description, BigDecimal price) {
        return jdbc.sql("INSERT INTO product (id, tenant_id, sku, name, description, price, currency, status, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING " + COLUMNS)
                .param(UUID.randomUUID()).param(tenantId).param(sku).param(name).param(description)
                .param(price).param(Product.CURRENCY).param(Product.ACTIVE).param(DataOrigin.SYNTHETIC)
                .query(MAPPER).single();
    }

    Optional<Product> findById(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE id = ? AND tenant_id = ?"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    Product update(UUID tenantId, UUID id, String name, String description, BigDecimal price) {
        return jdbc.sql("UPDATE product SET name = ?, description = ?, price = ? WHERE id = ? AND tenant_id = ? "
                        + "RETURNING " + COLUMNS)
                .param(name).param(description).param(price).param(id).param(tenantId)
                .query(MAPPER).single();
    }

    void archive(UUID tenantId, UUID id) {
        jdbc.sql("UPDATE product SET status = ? WHERE id = ? AND tenant_id = ?")
                .param(Product.ARCHIVED).param(id).param(tenantId).update();
    }

    List<Product> list(UUID tenantId, String status, int limit, long offset) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE tenant_id = ? AND status = ? "
                        + "ORDER BY name, id LIMIT ? OFFSET ?")
                .param(tenantId).param(status).param(limit).param(offset).query(MAPPER).list();
    }

    long count(UUID tenantId, String status) {
        return jdbc.sql("SELECT count(*) FROM product WHERE tenant_id = ? AND status = ?")
                .param(tenantId).param(status).query(Long.class).single();
    }
}
