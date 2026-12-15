package com.kitlisto.marketplace;

import com.kitlisto.marketplace.MarketplaceModels.Deposit;
import com.kitlisto.marketplace.MarketplaceModels.Facets;
import com.kitlisto.marketplace.MarketplaceModels.InstitutionResult;
import com.kitlisto.marketplace.MarketplaceModels.KitProduct;
import com.kitlisto.marketplace.MarketplaceModels.ListItem;
import com.kitlisto.marketplace.MarketplaceModels.ListResult;
import com.kitlisto.marketplace.MarketplaceModels.OfferCard;
import com.kitlisto.marketplace.MarketplaceModels.OfferFilter;
import com.kitlisto.marketplace.MarketplaceModels.OfferItem;
import com.kitlisto.marketplace.MarketplaceModels.PickupStore;
import com.kitlisto.marketplace.MarketplaceModels.Seller;
import com.kitlisto.marketplace.MarketplaceModels.Substitute;
import com.kitlisto.shared.SupplyCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Array;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Consultas del portal (modo marketplace, solo lectura). RLS ya limita a lo publicado de tenants verificados; aca se
 * aplica la visibilidad completa de una oferta: estado publicada o sin stock, version vigente, lista activa,
 * institucion y libreria verificadas, vigencia iniciada y no vencida (fecha de Jujuy) y al menos una sucursal activa.
 */
@Repository
class MarketplaceRepository {

    /** Lista visible: version vigente de una lista activa de una institucion verificada (alias v, l, i, y, g). */
    private static final String LIST_FROM = """
              FROM school_list_version v
              JOIN school_list l ON l.id = v.list_id AND l.tenant_id = v.tenant_id AND l.status = 'ACTIVE'
              JOIN tenant i ON i.id = v.tenant_id AND i.kind = 'INSTITUTION' AND i.status = 'VERIFIED'
              JOIN academic_year y ON y.id = l.academic_year_id AND y.tenant_id = l.tenant_id
              JOIN grade g ON g.id = l.grade_id AND g.tenant_id = l.tenant_id
             WHERE v.status = 'PUBLISHED'
            """;

    /**
     * Oferta visible (alias o), ademas de que su lista lo sea. Empieza con un espacio: un text block descarta el
     * espacio final de la linea que lo precede ("AND """ + ...).
     */
    private static final String OFFER_VISIBLE = " " + """
            o.status IN ('PUBLISHED', 'OUT_OF_STOCK')
            AND o.valid_until >= :today AND (o.valid_from IS NULL OR o.valid_from <= :today)
            AND EXISTS (SELECT 1 FROM tenant b WHERE b.id = o.tenant_id AND b.kind = 'BOOKSTORE' AND b.status = 'VERIFIED')
            AND EXISTS (SELECT 1 FROM offer_store os JOIN store s ON s.id = os.store_id AND s.tenant_id = os.tenant_id
                         WHERE os.offer_id = o.id AND s.status = 'ACTIVE')
            """;

    private static final String LIST_COLUMNS = """
            SELECT v.id AS version_id, i.name AS institution_name, i.slug AS institution_slug, y.year, g.level,
                   g.name AS grade_name, l.division, v.version_number, v.published_at,
                   (SELECT count(*) FROM school_list_item si WHERE si.version_id = v.id) AS item_count,
                   (SELECT count(*) FROM offer o WHERE o.list_version_id = v.id AND """ + OFFER_VISIBLE + ") AS offer_count\n";

    private static final RowMapper<ListResult> LIST = (rs, n) -> new ListResult(rs.getObject("version_id", UUID.class),
            rs.getString("institution_name"), rs.getString("institution_slug"), rs.getInt("year"), rs.getString("level"),
            rs.getString("grade_name"), rs.getString("division"), rs.getInt("version_number"),
            instant(rs.getObject("published_at", OffsetDateTime.class)), rs.getInt("item_count"), rs.getInt("offer_count"));

    private static final String CARD_SELECT = """
            SELECT o.id, o.tenant_id, o.title, o.description, o.price, o.currency, o.deposit_type, o.deposit_value, o.pay_at_store,
                   (o.pay_online AND b.plan = 'PRO') AS pay_online, o.available_kits > 0 AS available, o.valid_from, o.valid_until, o.published_at,
                   o.list_version_id, b.name AS seller_name, b.slug AS seller_slug,
                   (SELECT count(*) FROM school_list_item si WHERE si.version_id = o.list_version_id AND si.mandatory)
                     AS mandatory_total,
                   (SELECT count(*) FROM school_list_item si WHERE si.version_id = o.list_version_id AND NOT si.mandatory)
                     AS optional_total,
                   (SELECT count(*) FROM offer_item oi JOIN school_list_item si
                       ON si.version_id = oi.list_version_id AND si.position = oi.item_position
                     WHERE oi.offer_id = o.id AND si.mandatory) AS mandatory_covered,
                   (SELECT count(*) FROM offer_item oi JOIN school_list_item si
                       ON si.version_id = oi.list_version_id AND si.position = oi.item_position
                     WHERE oi.offer_id = o.id AND NOT si.mandatory) AS optional_covered,
                   ARRAY(SELECT DISTINCT s.city FROM offer_store os JOIN store s
                           ON s.id = os.store_id AND s.tenant_id = os.tenant_id
                          WHERE os.offer_id = o.id AND s.status = 'ACTIVE' ORDER BY s.city) AS cities
              FROM offer o
              JOIN tenant b ON b.id = o.tenant_id
              JOIN school_list_version v ON v.id = o.list_version_id AND v.status = 'PUBLISHED'
              JOIN school_list l ON l.id = v.list_id AND l.tenant_id = v.tenant_id AND l.status = 'ACTIVE'
              JOIN tenant i ON i.id = v.tenant_id AND i.kind = 'INSTITUTION' AND i.status = 'VERIFIED'
             WHERE """ + OFFER_VISIBLE;

    private static final RowMapper<OfferCard> CARD = (rs, n) -> new OfferCard(rs.getObject("id", UUID.class),
            rs.getString("title"), new Seller(rs.getString("seller_name"), rs.getString("seller_slug")),
            rs.getBigDecimal("price"), rs.getString("currency").strip(),
            rs.getString("deposit_type") == null ? null
                    : new Deposit(rs.getString("deposit_type"), rs.getBigDecimal("deposit_value")),
            rs.getBoolean("pay_at_store"), rs.getBoolean("pay_online"), rs.getBoolean("available"),
            date(rs.getDate("valid_until")), rs.getInt("mandatory_covered"), rs.getInt("mandatory_total"),
            rs.getInt("optional_covered"), rs.getInt("optional_total"), strings(rs.getArray("cities")));

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<Substitute>> SUBSTITUTES = new TypeReference<>() {
    };

    private final JdbcClient jdbc;

    MarketplaceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Instituciones con al menos una oferta visible; {@code pattern} ya escapado para ILIKE (o null). */
    List<InstitutionResult> institutions(String pattern, LocalDate today, int limit, long offset) {
        return jdbc.sql("SELECT i.slug, i.name, count(DISTINCT v.id) AS list_count " + LIST_FROM
                        + " AND (CAST(:pattern AS text) IS NULL OR i.name ILIKE :pattern ESCAPE '\\')"
                        + " AND EXISTS (SELECT 1 FROM offer o WHERE o.list_version_id = v.id AND " + OFFER_VISIBLE + ")"
                        + " GROUP BY i.slug, i.name ORDER BY i.name, i.slug LIMIT :limit OFFSET :offset")
                .param("pattern", pattern).param("today", today).param("limit", limit).param("offset", offset)
                .query((rs, n) -> new InstitutionResult(rs.getString("slug"), rs.getString("name"), rs.getInt("list_count")))
                .list();
    }

    long countInstitutions(String pattern, LocalDate today) {
        return jdbc.sql("SELECT count(DISTINCT i.id) " + LIST_FROM
                        + " AND (CAST(:pattern AS text) IS NULL OR i.name ILIKE :pattern ESCAPE '\\')"
                        + " AND EXISTS (SELECT 1 FROM offer o WHERE o.list_version_id = v.id AND " + OFFER_VISIBLE + ")")
                .param("pattern", pattern).param("today", today).query(Long.class).single();
    }

    /** Listas vigentes de una institucion (con o sin ofertas). */
    List<ListResult> lists(String institutionSlug, LocalDate today) {
        return jdbc.sql(LIST_COLUMNS + LIST_FROM + " AND i.slug = :slug"
                        + " ORDER BY y.year DESC, g.level, g.name, l.division NULLS FIRST, v.id")
                .param("slug", institutionSlug).param("today", today).query(LIST).list();
    }

    Optional<ListResult> list(UUID versionId, LocalDate today) {
        return jdbc.sql(LIST_COLUMNS + LIST_FROM + " AND v.id = :version")
                .param("version", versionId).param("today", today).query(LIST).optional();
    }

    List<ListItem> items(UUID versionId) {
        return jdbc.sql("SELECT position, category, description, quantity, mandatory, notes FROM school_list_item "
                        + "WHERE version_id = :version ORDER BY position")
                .param("version", versionId)
                .query((rs, n) -> new ListItem(rs.getInt("position"), SupplyCategory.valueOf(rs.getString("category")),
                        rs.getString("description"), rs.getInt("quantity"), rs.getBoolean("mandatory"),
                        rs.getString("notes")))
                .list();
    }

    /** Ofertas visibles de una lista: con stock primero, luego por precio. */
    List<OfferCard> offers(UUID versionId, OfferFilter filter, LocalDate today, int limit) {
        StringBuilder sql = new StringBuilder(CARD_SELECT).append(" AND o.list_version_id = :version");
        Map<String, Object> params = new HashMap<>(Map.of("version", versionId, "today", today, "limit", limit));
        if (filter.payment() != null) {
            sql.append(switch (filter.payment()) {
                case STORE -> " AND o.pay_at_store";
                case DEPOSIT -> " AND o.deposit_type IS NOT NULL";
                case ONLINE -> " AND o.pay_online AND b.plan = 'PRO'";
            });
        }
        if (filter.sellerSlug() != null) {
            sql.append(" AND b.slug = :seller");
            params.put("seller", filter.sellerSlug());
        }
        if (filter.city() != null) {
            sql.append(" AND EXISTS (SELECT 1 FROM offer_store os JOIN store s ON s.id = os.store_id "
                    + "AND s.tenant_id = os.tenant_id WHERE os.offer_id = o.id AND s.status = 'ACTIVE' "
                    + "AND lower(s.city) = lower(:city))");
            params.put("city", filter.city());
        }
        if (filter.inStockOnly()) {
            sql.append(" AND o.available_kits > 0");
        }
        sql.append(" ORDER BY (o.available_kits > 0) DESC, o.price, o.published_at, o.id LIMIT :limit");
        return jdbc.sql(sql.toString()).params(params).query(CARD).list();
    }

    /** Librerias y ciudades de retiro de las ofertas visibles de la lista (para los filtros, sin aplicarlos). */
    Facets facets(UUID versionId, LocalDate today) {
        List<Seller> sellers = jdbc.sql("SELECT DISTINCT b.name, b.slug FROM offer o JOIN tenant b ON b.id = o.tenant_id "
                        + "WHERE o.list_version_id = :version AND " + OFFER_VISIBLE + " ORDER BY b.name, b.slug")
                .param("version", versionId).param("today", today)
                .query((rs, n) -> new Seller(rs.getString("name"), rs.getString("slug"))).list();
        List<String> cities = jdbc.sql("SELECT DISTINCT s.city FROM offer o JOIN offer_store os ON os.offer_id = o.id "
                        + "JOIN store s ON s.id = os.store_id AND s.tenant_id = os.tenant_id "
                        + "WHERE o.list_version_id = :version AND s.status = 'ACTIVE' AND " + OFFER_VISIBLE
                        + " ORDER BY s.city")
                .param("version", versionId).param("today", today).query(String.class).list();
        return new Facets(sellers, cities);
    }

    /** Oferta visible con datos del detalle (descripcion, vigencia, publicacion y version). */
    Optional<VisibleOffer> offer(UUID id, LocalDate today) {
        return jdbc.sql(CARD_SELECT + " AND o.id = :id").param("id", id).param("today", today)
                .query((rs, n) -> new VisibleOffer(CARD.mapRow(rs, n), rs.getString("description"),
                        date(rs.getDate("valid_from")), instant(rs.getObject("published_at", OffsetDateTime.class)),
                        rs.getObject("list_version_id", UUID.class), rs.getObject("tenant_id", UUID.class)))
                .optional();
    }

    /** {@code sellerTenantId} es interno (para pedidos): nunca se serializa. */
    record VisibleOffer(OfferCard card, String description, LocalDate validFrom, Instant publishedAt, UUID versionId,
                        UUID sellerTenantId) {
    }

    List<PickupStore> stores(UUID offerId) {
        return jdbc.sql("SELECT s.id, s.name, s.address_line, s.city, s.province, s.pickup_notes FROM offer_store os "
                        + "JOIN store s ON s.id = os.store_id AND s.tenant_id = os.tenant_id "
                        + "WHERE os.offer_id = :offer AND s.status = 'ACTIVE' ORDER BY s.name, s.id")
                .param("offer", offerId)
                .query((rs, n) -> new PickupStore(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("address_line"),
                        rs.getString("city"), rs.getString("province"), rs.getString("pickup_notes")))
                .list();
    }

    /** Articulos de la lista con el producto congelado de la oferta (null si no esta en el kit). */
    List<OfferItem> offerItems(UUID offerId, UUID versionId) {
        return jdbc.sql("""
                        SELECT si.position, si.category, si.description, si.quantity, si.mandatory, si.notes,
                               oi.frozen_name, oi.frozen_brand, oi.quantity AS kit_quantity,
                               oi.frozen_substitutes::text AS substitutes
                          FROM school_list_item si
                          LEFT JOIN offer_item oi ON oi.offer_id = :offer AND oi.list_version_id = si.version_id
                                                 AND oi.item_position = si.position AND oi.frozen_sku IS NOT NULL
                         WHERE si.version_id = :version
                         ORDER BY si.position""")
                .param("offer", offerId).param("version", versionId)
                .query((rs, n) -> new OfferItem(rs.getInt("position"), SupplyCategory.valueOf(rs.getString("category")),
                        rs.getString("description"), rs.getInt("quantity"), rs.getBoolean("mandatory"),
                        rs.getString("notes"), product(rs)))
                .list();
    }

    private static KitProduct product(ResultSet rs) throws SQLException {
        String name = rs.getString("frozen_name");
        if (name == null) {
            return null;
        }
        String substitutes = rs.getString("substitutes");
        return new KitProduct(name, rs.getString("frozen_brand"), rs.getInt("kit_quantity"),
                substitutes == null ? List.of() : JSON.readValue(substitutes, SUBSTITUTES));
    }

    private static LocalDate date(Date value) {
        return value == null ? null : value.toLocalDate();
    }

    private static Instant instant(OffsetDateTime value) {
        return value == null ? null : value.toInstant();
    }

    private static List<String> strings(Array array) throws SQLException {
        return array == null ? List.of() : Arrays.stream((Object[]) array.getArray()).map(String::valueOf).toList();
    }
}
