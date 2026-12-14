package com.kitlisto.catalog.product;

import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.SupplyCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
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
            "id, sku, name, description, category, brand, price, currency, status, created_at, updated_at";

    private static final RowMapper<Product> MAPPER = (rs, n) -> new Product(
            rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"), rs.getString("description"),
            SupplyCategory.valueOf(rs.getString("category")), rs.getString("brand"),
            rs.getBigDecimal("price"), rs.getString("currency").strip(), rs.getString("status"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;

    ProductRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Product insert(UUID tenantId, Product.Draft draft) {
        return jdbc.sql("INSERT INTO product (id, tenant_id, sku, name, description, category, brand, price, currency, "
                        + "status, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING " + COLUMNS)
                .param(UUID.randomUUID()).param(tenantId).param(draft.sku()).param(draft.name())
                .param(draft.description()).param(draft.category().name()).param(draft.brand()).param(draft.price())
                .param(Product.CURRENCY).param(Product.ACTIVE).param(DataOrigin.SYNTHETIC)
                .query(MAPPER).single();
    }

    Optional<Product> findById(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE id = ? AND tenant_id = ?"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(MAPPER).optional();
    }

    /** Productos (de cualquier estado) con esos SKU; con forUpdate los bloquea en orden de SKU (sin interbloqueos). */
    List<Product> findBySkus(UUID tenantId, List<String> skus, boolean forUpdate) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE tenant_id = ? AND sku = ANY(?) ORDER BY sku"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param(tenantId).param(skus.toArray(String[]::new)).query(MAPPER).list();
    }

    List<Product> findByIds(UUID tenantId, List<UUID> ids) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE tenant_id = ? AND id = ANY(?)")
                .param(tenantId).param(ids.toArray(UUID[]::new)).query(MAPPER).list();
    }

    Product update(UUID tenantId, UUID id, String name, String description, SupplyCategory category, String brand,
                   BigDecimal price) {
        return jdbc.sql("UPDATE product SET name = ?, description = ?, category = ?, brand = ?, price = ? "
                        + "WHERE id = ? AND tenant_id = ? RETURNING " + COLUMNS)
                .param(name).param(description).param(category.name()).param(brand).param(price)
                .param(id).param(tenantId).query(MAPPER).single();
    }

    void archive(UUID tenantId, UUID id) {
        jdbc.sql("UPDATE product SET status = ? WHERE id = ? AND tenant_id = ?")
                .param(Product.ARCHIVED).param(id).param(tenantId).update();
    }

    List<Product> list(UUID tenantId, Product.Filter filter, int limit, long offset) {
        Where where = where(tenantId, filter);
        where.params.add(limit);
        where.params.add(offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM product WHERE " + where.sql + " ORDER BY name, id LIMIT ? OFFSET ?")
                .params(where.params).query(MAPPER).list();
    }

    long count(UUID tenantId, Product.Filter filter) {
        Where where = where(tenantId, filter);
        return jdbc.sql("SELECT count(*) FROM product WHERE " + where.sql).params(where.params)
                .query(Long.class).single();
    }

    private record Where(String sql, List<Object> params) {
    }

    /** Solo fragmentos fijos de SQL; los valores del usuario van siempre como parametros. */
    private static Where where(UUID tenantId, Product.Filter filter) {
        StringBuilder sql = new StringBuilder("tenant_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(tenantId);
        if (filter.status() != null) {
            sql.append(" AND status = ?");
            params.add(filter.status());
        }
        if (filter.category() != null) {
            sql.append(" AND category = ?");
            params.add(filter.category().name());
        }
        if (filter.query() != null) {
            String pattern = "%" + escapeLike(filter.query().toLowerCase(java.util.Locale.ROOT)) + "%";
            sql.append(" AND (lower(name) LIKE ? ESCAPE '\\' OR lower(sku) LIKE ? ESCAPE '\\')");
            params.add(pattern);
            params.add(pattern);
        }
        return new Where(sql.toString(), params);
    }

    static String escapeLike(String text) {
        return text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
