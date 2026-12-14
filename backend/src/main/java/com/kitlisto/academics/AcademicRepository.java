package com.kitlisto.academics;

import com.kitlisto.shared.DataOrigin;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Acceso a academic_year y grade. Toda consulta filtra tambien por tenant_id (ademas de RLS). Debe invocarse dentro
 * de un caso de uso {@code @TenantTransactional}.
 */
@Repository
class AcademicRepository {

    private static final RowMapper<AcademicYear> YEAR = (rs, n) -> new AcademicYear(
            rs.getObject("id", UUID.class), rs.getInt("year"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant());

    private static final RowMapper<Grade> GRADE = (rs, n) -> new Grade(
            rs.getObject("id", UUID.class), EducationLevel.valueOf(rs.getString("level")), rs.getString("name"),
            rs.getInt("sort_order"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
            rs.getObject("updated_at", OffsetDateTime.class).toInstant());

    private static final String GRADE_COLUMNS = "id, level, name, sort_order, created_at, updated_at";

    private final JdbcClient jdbc;

    AcademicRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<AcademicYear> listYears(UUID tenantId) {
        return jdbc.sql("SELECT id, year, created_at FROM academic_year WHERE tenant_id = ? ORDER BY year DESC")
                .param(tenantId).query(YEAR).list();
    }

    Optional<AcademicYear> findYear(UUID tenantId, UUID id) {
        return jdbc.sql("SELECT id, year, created_at FROM academic_year WHERE id = ? AND tenant_id = ?")
                .param(id).param(tenantId).query(YEAR).optional();
    }

    AcademicYear insertYear(UUID tenantId, int year) {
        return jdbc.sql("INSERT INTO academic_year (id, tenant_id, year, data_origin) VALUES (?, ?, ?, ?) "
                        + "RETURNING id, year, created_at")
                .param(UUID.randomUUID()).param(tenantId).param(year).param(DataOrigin.SYNTHETIC)
                .query(YEAR).single();
    }

    List<Grade> listGrades(UUID tenantId) {
        return jdbc.sql("SELECT " + GRADE_COLUMNS + " FROM grade WHERE tenant_id = ? "
                        + "ORDER BY CASE level WHEN 'INICIAL' THEN 0 ELSE 1 END, sort_order, lower(name), id")
                .param(tenantId).query(GRADE).list();
    }

    Optional<Grade> findGrade(UUID tenantId, UUID id, boolean forUpdate) {
        return jdbc.sql("SELECT " + GRADE_COLUMNS + " FROM grade WHERE id = ? AND tenant_id = ?"
                        + (forUpdate ? " FOR UPDATE" : ""))
                .param(id).param(tenantId).query(GRADE).optional();
    }

    Grade insertGrade(UUID tenantId, EducationLevel level, String name, int sortOrder) {
        return jdbc.sql("INSERT INTO grade (id, tenant_id, level, name, sort_order, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?) RETURNING " + GRADE_COLUMNS)
                .param(UUID.randomUUID()).param(tenantId).param(level.name()).param(name).param(sortOrder)
                .param(DataOrigin.SYNTHETIC).query(GRADE).single();
    }

    Grade updateGrade(UUID tenantId, UUID id, String name, int sortOrder) {
        return jdbc.sql("UPDATE grade SET name = ?, sort_order = ? WHERE id = ? AND tenant_id = ? RETURNING " + GRADE_COLUMNS)
                .param(name).param(sortOrder).param(id).param(tenantId).query(GRADE).single();
    }
}
