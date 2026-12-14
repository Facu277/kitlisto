package com.kitlisto.schoollists;

import com.kitlisto.academics.EducationLevel;
import com.kitlisto.schoollists.SchoolListModels.ListItem;
import com.kitlisto.schoollists.SchoolListModels.ListVersion;
import com.kitlisto.schoollists.SchoolListModels.NewItem;
import com.kitlisto.schoollists.SchoolListModels.PublishedListSummary;
import com.kitlisto.schoollists.SchoolListModels.SchoolListSummary;
import com.kitlisto.schoollists.SchoolListModels.VersionInfo;
import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.SupplyCategory;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Acceso a school_list, school_list_version y school_list_item. Las consultas de la institucion filtran por tenant_id
 * (ademas de RLS); las de libreria filtran explicitamente version vigente, lista activa e institucion verificada.
 * Debe invocarse dentro de un caso de uso {@code @TenantTransactional}.
 */
@Repository
class SchoolListRepository {

    private static final String LEVEL_ORDER = "CASE g.level WHEN 'INICIAL' THEN 0 ELSE 1 END";

    private static final String SUMMARY_SELECT = """
            SELECT l.id, l.academic_year_id, y.year, l.grade_id, g.level, g.name AS grade_name, l.division, l.status,
                   l.updated_at,
                   (SELECT v.version_number FROM school_list_version v
                     WHERE v.list_id = l.id AND v.tenant_id = l.tenant_id AND v.status = 'PUBLISHED') AS published_version,
                   (SELECT v.version_number FROM school_list_version v
                     WHERE v.list_id = l.id AND v.tenant_id = l.tenant_id AND v.status IN ('DRAFT', 'SUBMITTED')) AS draft_version
              FROM school_list l
              JOIN academic_year y ON y.id = l.academic_year_id AND y.tenant_id = l.tenant_id
              JOIN grade g ON g.id = l.grade_id AND g.tenant_id = l.tenant_id
            """;

    private static final String SUMMARY_ORDER = " ORDER BY y.year DESC, " + LEVEL_ORDER
            + ", g.sort_order, lower(g.name), lower(coalesce(l.division, '')), l.id";

    private static final RowMapper<SchoolListSummary> SUMMARY = (rs, n) -> new SchoolListSummary(
            rs.getObject("id", UUID.class), rs.getObject("academic_year_id", UUID.class), rs.getInt("year"),
            rs.getObject("grade_id", UUID.class), EducationLevel.valueOf(rs.getString("level")),
            rs.getString("grade_name"), rs.getString("division"), rs.getString("status"),
            (Integer) rs.getObject("published_version"), (Integer) rs.getObject("draft_version"),
            instant(rs, "updated_at"));

    private static final RowMapper<ListItem> ITEM = (rs, n) -> new ListItem(
            rs.getInt("position"), SupplyCategory.valueOf(rs.getString("category")), rs.getString("description"),
            rs.getInt("quantity"), rs.getBoolean("mandatory"), rs.getString("notes"));

    private static final RowMapper<VersionInfo> VERSION_INFO = (rs, n) -> new VersionInfo(
            rs.getObject("id", UUID.class), rs.getInt("version_number"), rs.getString("status"),
            instant(rs, "published_at"));

    private static final String PUBLISHED_SELECT = """
            SELECT v.id AS version_id, l.id AS list_id, t.name AS institution_name, t.slug AS institution_slug, y.year,
                   g.level, g.name AS grade_name, l.division, v.version_number, v.published_at, v.status AS version_status,
                   (SELECT count(*) FROM school_list_item i WHERE i.version_id = v.id AND i.tenant_id = v.tenant_id) AS item_count
              FROM school_list_version v
              JOIN school_list l ON l.id = v.list_id AND l.tenant_id = v.tenant_id
              JOIN tenant t ON t.id = v.tenant_id
              JOIN academic_year y ON y.id = l.academic_year_id AND y.tenant_id = l.tenant_id
              JOIN grade g ON g.id = l.grade_id AND g.tenant_id = l.tenant_id
             WHERE l.status = 'ACTIVE' AND t.kind = 'INSTITUTION' AND t.status = 'VERIFIED'
            """;

    private static final RowMapper<PublishedListSummary> PUBLISHED = (rs, n) -> new PublishedListSummary(
            rs.getObject("version_id", UUID.class), rs.getObject("list_id", UUID.class),
            rs.getString("institution_name"), rs.getString("institution_slug"), rs.getInt("year"),
            EducationLevel.valueOf(rs.getString("level")), rs.getString("grade_name"), rs.getString("division"),
            rs.getInt("version_number"), instant(rs, "published_at"), rs.getInt("item_count"));

    private final JdbcClient jdbc;

    SchoolListRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------------------------------ institucion

    UUID insertList(UUID tenantId, UUID academicYearId, UUID gradeId, String division) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO school_list (id, tenant_id, academic_year_id, grade_id, division, status, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?)")
                .param(id).param(tenantId).param(academicYearId).param(gradeId).param(division)
                .param(DataOrigin.SYNTHETIC).update();
        return id;
    }

    /** Bloquea la lista (serializa guardar, publicar, nueva version y archivar) y devuelve su estado. */
    Optional<String> lockList(UUID tenantId, UUID listId) {
        return jdbc.sql("SELECT status FROM school_list WHERE id = ? AND tenant_id = ? FOR UPDATE")
                .param(listId).param(tenantId).query(String.class).optional();
    }

    Optional<SchoolListSummary> findSummary(UUID tenantId, UUID listId) {
        return jdbc.sql(SUMMARY_SELECT + " WHERE l.tenant_id = ? AND l.id = ?")
                .param(tenantId).param(listId).query(SUMMARY).optional();
    }

    List<SchoolListSummary> listSummaries(UUID tenantId, boolean includeArchived, int limit, long offset) {
        return jdbc.sql(SUMMARY_SELECT + " WHERE l.tenant_id = ?" + (includeArchived ? "" : " AND l.status <> 'ARCHIVED'")
                        + SUMMARY_ORDER + " LIMIT ? OFFSET ?")
                .param(tenantId).param(limit).param(offset).query(SUMMARY).list();
    }

    long countLists(UUID tenantId, boolean includeArchived) {
        return jdbc.sql("SELECT count(*) FROM school_list WHERE tenant_id = ?"
                        + (includeArchived ? "" : " AND status <> 'ARCHIVED'"))
                .param(tenantId).query(Long.class).single();
    }

    void archiveList(UUID tenantId, UUID listId) {
        jdbc.sql("UPDATE school_list SET status = 'ARCHIVED' WHERE id = ? AND tenant_id = ?")
                .param(listId).param(tenantId).update();
    }

    UUID insertVersion(UUID tenantId, UUID listId, int number) {
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, status, data_origin) "
                        + "VALUES (?, ?, ?, ?, 'DRAFT', ?)")
                .param(id).param(tenantId).param(listId).param(number).param(DataOrigin.SYNTHETIC).update();
        return id;
    }

    int nextVersionNumber(UUID tenantId, UUID listId) {
        return jdbc.sql("SELECT coalesce(max(version_number), 0) + 1 FROM school_list_version WHERE list_id = ? AND tenant_id = ?")
                .param(listId).param(tenantId).query(Integer.class).single();
    }

    /** Version en uno de los estados dados (como maximo una por los indices parciales), sin items. */
    Optional<ListVersion> findVersionByStatus(UUID tenantId, UUID listId, List<String> statuses) {
        return jdbc.sql("SELECT id, version_number, status, revision, published_at FROM school_list_version "
                        + "WHERE list_id = :list AND tenant_id = :tenant AND status IN (:statuses)")
                .param("list", listId).param("tenant", tenantId).param("statuses", statuses)
                .query((rs, n) -> version(rs, List.of())).optional();
    }

    Optional<ListVersion> findVersionByNumber(UUID tenantId, UUID listId, int number) {
        return jdbc.sql("SELECT id, version_number, status, revision, published_at FROM school_list_version "
                        + "WHERE list_id = ? AND tenant_id = ? AND version_number = ?")
                .param(listId).param(tenantId).param(number)
                .query((rs, n) -> version(rs, List.of())).optional();
    }

    List<VersionInfo> versions(UUID tenantId, UUID listId) {
        return jdbc.sql("SELECT id, version_number, status, published_at FROM school_list_version "
                        + "WHERE list_id = ? AND tenant_id = ? ORDER BY version_number DESC")
                .param(listId).param(tenantId).query(VERSION_INFO).list();
    }

    List<ListItem> items(UUID tenantId, UUID versionId) {
        return jdbc.sql("SELECT position, category, description, quantity, mandatory, notes FROM school_list_item "
                        + "WHERE version_id = ? AND tenant_id = ? ORDER BY position")
                .param(versionId).param(tenantId).query(ITEM).list();
    }

    int countItems(UUID tenantId, UUID versionId) {
        return jdbc.sql("SELECT count(*) FROM school_list_item WHERE version_id = ? AND tenant_id = ?")
                .param(versionId).param(tenantId).query(Integer.class).single();
    }

    void replaceItems(UUID tenantId, UUID versionId, List<NewItem> items) {
        jdbc.sql("DELETE FROM school_list_item WHERE version_id = ? AND tenant_id = ?")
                .param(versionId).param(tenantId).update();
        int position = 1;
        for (NewItem item : items) {
            jdbc.sql("INSERT INTO school_list_item (id, tenant_id, version_id, position, category, description, quantity, "
                            + "mandatory, notes, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                    .param(UUID.randomUUID()).param(tenantId).param(versionId).param(position++)
                    .param(item.category().name()).param(item.description()).param(item.quantity())
                    .param(item.mandatory()).param(item.notes()).param(DataOrigin.SYNTHETIC).update();
        }
    }

    void copyItems(UUID tenantId, UUID fromVersionId, UUID toVersionId) {
        jdbc.sql("""
                        INSERT INTO school_list_item (id, tenant_id, version_id, position, category, description, quantity,
                                                      mandatory, notes, data_origin)
                        SELECT gen_random_uuid(), tenant_id, ?, position, category, description, quantity, mandatory, notes, ?
                          FROM school_list_item WHERE version_id = ? AND tenant_id = ?""")
                .param(toVersionId).param(DataOrigin.SYNTHETIC).param(fromVersionId).param(tenantId).update();
    }

    /** Incrementa la revision del borrador solo si coincide con la esperada; devuelve si se aplico. */
    boolean bumpRevision(UUID tenantId, UUID versionId, int expectedRevision) {
        return jdbc.sql("UPDATE school_list_version SET revision = revision + 1 "
                        + "WHERE id = ? AND tenant_id = ? AND status = 'DRAFT' AND revision = ?")
                .param(versionId).param(tenantId).param(expectedRevision).update() == 1;
    }

    void supersede(UUID tenantId, UUID versionId) {
        jdbc.sql("UPDATE school_list_version SET status = 'SUPERSEDED' WHERE id = ? AND tenant_id = ? AND status = 'PUBLISHED'")
                .param(versionId).param(tenantId).update();
    }

    void publish(UUID tenantId, UUID versionId, UUID userId) {
        jdbc.sql("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now(), published_by = ? "
                        + "WHERE id = ? AND tenant_id = ? AND status = 'DRAFT'")
                .param(userId).param(versionId).param(tenantId).update();
    }

    // ------------------------------------------------------------------------------------------ librerias

    List<PublishedListSummary> listPublished(Integer year, String institutionSlug, int limit, long offset) {
        return jdbc.sql(PUBLISHED_SELECT + " AND v.status = 'PUBLISHED'" + publishedFilters(year, institutionSlug)
                        + " ORDER BY lower(t.name), t.id, y.year DESC, " + LEVEL_ORDER
                        + ", g.sort_order, lower(g.name), lower(coalesce(l.division, '')), v.id LIMIT :limit OFFSET :offset")
                .params(publishedParams(year, institutionSlug)).param("limit", limit).param("offset", offset)
                .query(PUBLISHED).list();
    }

    long countPublished(Integer year, String institutionSlug) {
        return jdbc.sql("SELECT count(*) FROM (" + PUBLISHED_SELECT + " AND v.status = 'PUBLISHED'"
                        + publishedFilters(year, institutionSlug) + ") published")
                .params(publishedParams(year, institutionSlug)).query(Long.class).single();
    }

    /** Version publicada (vigente o reemplazada) de una lista activa de institucion verificada. */
    Optional<PublishedVersionRow> findPublished(UUID versionId) {
        return jdbc.sql(PUBLISHED_SELECT + " AND v.status IN ('PUBLISHED', 'SUPERSEDED') AND v.id = :version")
                .param("version", versionId)
                .query((rs, n) -> new PublishedVersionRow(PUBLISHED.mapRow(rs, n), rs.getString("version_status")))
                .optional();
    }

    /** Items de una version publicada (RLS permite leerlos solo si la version es PUBLISHED/SUPERSEDED). */
    List<ListItem> publishedItems(UUID versionId) {
        return jdbc.sql("""
                        SELECT i.position, i.category, i.description, i.quantity, i.mandatory, i.notes
                          FROM school_list_item i
                          JOIN school_list_version v ON v.id = i.version_id AND v.tenant_id = i.tenant_id
                         WHERE i.version_id = ? AND v.status IN ('PUBLISHED', 'SUPERSEDED')
                         ORDER BY i.position""")
                .param(versionId).query(ITEM).list();
    }

    record PublishedVersionRow(PublishedListSummary summary, String status) {
    }

    private static String publishedFilters(Integer year, String institutionSlug) {
        return (year == null ? "" : " AND y.year = :year") + (institutionSlug == null ? "" : " AND t.slug = :slug");
    }

    private static Map<String, Object> publishedParams(Integer year, String institutionSlug) {
        Map<String, Object> params = new HashMap<>();
        if (year != null) {
            params.put("year", year);
        }
        if (institutionSlug != null) {
            params.put("slug", institutionSlug);
        }
        return params;
    }

    private static ListVersion version(ResultSet rs, List<ListItem> items) throws SQLException {
        return new ListVersion(rs.getObject("id", UUID.class), rs.getInt("version_number"), rs.getString("status"),
                rs.getInt("revision"), instant(rs, "published_at"), items);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }
}
