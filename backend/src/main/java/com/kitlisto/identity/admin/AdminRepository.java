package com.kitlisto.identity.admin;

import com.kitlisto.shared.DataOrigin;
import com.kitlisto.shared.PageResult;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * SQL de administracion. Corre siempre dentro de una transaccion en modo admin de plataforma (RLS): tenant, membresias,
 * invitaciones y auditoria. app_user no tiene RLS. Las fechas de vencimiento se comparan con el reloj de la aplicacion.
 */
@Repository
class AdminRepository {

    /** Estado de la invitacion de un usuario: ACCEPTED, PENDING, EXPIRED o NONE (cuenta creada sin invitacion). */
    private static final String INVITATION_STATE = """
            CASE WHEN EXISTS (SELECT 1 FROM account_invitation i WHERE i.user_id = %1$s AND i.used_at IS NOT NULL)
                      THEN 'ACCEPTED'
                 WHEN EXISTS (SELECT 1 FROM account_invitation i WHERE i.user_id = %1$s AND i.used_at IS NULL
                               AND i.revoked_at IS NULL AND i.expires_at > :now) THEN 'PENDING'
                 WHEN EXISTS (SELECT 1 FROM account_invitation i WHERE i.user_id = %1$s) THEN 'EXPIRED'
                 ELSE 'NONE' END""";

    private static final String TENANT_SELECT = """
            SELECT t.id, t.name, t.slug, t.kind, t.status, t.plan, t.created_at, t.verified_at,
                   u.id AS responsible_id, u.display_name AS responsible_name, u.email AS responsible_email,
                   u.status AS responsible_status, %s AS invitation
              FROM tenant t
              LEFT JOIN tenant_membership m ON m.tenant_id = t.id AND m.role IN ('BOOKSTORE_OWNER', 'INSTITUTION_ADMIN')
              LEFT JOIN app_user u ON u.id = m.user_id
            """.formatted(INVITATION_STATE.formatted("u.id"));

    private static final String FILTER = """
             WHERE (CAST(:kind AS text) IS NULL OR t.kind = CAST(:kind AS text))
               AND (CAST(:status AS text) IS NULL OR t.status = CAST(:status AS text))
               AND (CAST(:q AS text) IS NULL OR t.name ILIKE CAST(:q AS text) OR t.slug ILIKE CAST(:q AS text))
            """;

    record TenantRow(UUID id, String name, String slug, String kind, String status, String plan, Instant createdAt,
                     Instant verifiedAt, UUID responsibleId, String responsibleName, String responsibleEmail,
                     String responsibleStatus, String invitation) {
    }

    record MemberRow(UUID userId, String displayName, String email, String role, String status, String invitation) {
    }

    private static final RowMapper<TenantRow> TENANT = (rs, n) -> new TenantRow(rs.getObject("id", UUID.class),
            rs.getString("name"), rs.getString("slug"), rs.getString("kind"), rs.getString("status"),
            rs.getString("plan"), rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("verified_at") == null ? null : rs.getTimestamp("verified_at").toInstant(),
            rs.getObject("responsible_id", UUID.class), rs.getString("responsible_name"),
            rs.getString("responsible_email"), rs.getString("responsible_status"), rs.getString("invitation"));

    private final JdbcClient jdbc;

    AdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    PageResult<TenantRow> listTenants(String kind, String status, String query, int page, int size, Instant now) {
        String q = query == null || query.isBlank() ? null : "%" + escapeLike(query.strip()) + "%";
        long total = jdbc.sql("SELECT count(*) FROM tenant t" + FILTER)
                .param("kind", kind, Types.VARCHAR).param("status", status, Types.VARCHAR).param("q", q, Types.VARCHAR)
                .query(Long.class).single();
        List<TenantRow> rows = jdbc.sql(TENANT_SELECT + FILTER + " ORDER BY t.created_at DESC, t.id LIMIT :limit OFFSET :offset")
                .param("kind", kind, Types.VARCHAR).param("status", status, Types.VARCHAR).param("q", q, Types.VARCHAR)
                .param("now", utc(now)).param("limit", size).param("offset", (long) page * size)
                .query(TENANT).list();
        return PageResult.of(rows, page, size, total);
    }

    Optional<TenantRow> findTenant(UUID id, Instant now) {
        return jdbc.sql(TENANT_SELECT + " WHERE t.id = :id").param("id", id).param("now", utc(now))
                .query(TENANT).optional();
    }

    Optional<TenantRow> lockTenant(UUID id, Instant now) {
        return jdbc.sql(TENANT_SELECT + " WHERE t.id = :id FOR UPDATE OF t").param("id", id).param("now", utc(now))
                .query(TENANT).optional();
    }

    List<MemberRow> members(UUID tenantId, Instant now) {
        return jdbc.sql("SELECT u.id, u.display_name, u.email, m.role, u.status, " + INVITATION_STATE.formatted("u.id")
                        + " AS invitation FROM tenant_membership m JOIN app_user u ON u.id = m.user_id "
                        + "WHERE m.tenant_id = :tenantId ORDER BY m.created_at, u.id")
                .param("tenantId", tenantId).param("now", utc(now))
                .query((rs, n) -> new MemberRow(rs.getObject("id", UUID.class), rs.getString("display_name"),
                        rs.getString("email"), rs.getString("role"), rs.getString("status"),
                        rs.getString("invitation")))
                .list();
    }

    boolean slugExists(String slug) {
        return jdbc.sql("SELECT count(*) FROM tenant WHERE slug = ?").param(slug).query(Long.class).single() > 0;
    }

    boolean emailExists(String normalizedEmail) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE lower(email) = ?").param(normalizedEmail)
                .query(Long.class).single() > 0;
    }

    void insertUser(UUID id, String email, String unusablePasswordHash, String displayName) {
        jdbc.sql("INSERT INTO app_user (id, email, password_hash, display_name, status, data_origin) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', ?)")
                .param(id).param(email).param(unusablePasswordHash).param(displayName).param(DataOrigin.SYNTHETIC)
                .update();
    }

    void insertTenant(UUID id, String name, String slug, String kind, boolean verified, Instant now) {
        jdbc.sql("INSERT INTO tenant (id, name, slug, kind, status, verified_at, data_origin) "
                        + "VALUES (:id, :name, :slug, :kind, :status, :verifiedAt, :origin)")
                .param("id", id).param("name", name).param("slug", slug).param("kind", kind)
                .param("status", verified ? "VERIFIED" : "PENDING")
                .param("verifiedAt", verified ? utc(now) : null, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("origin", DataOrigin.SYNTHETIC).update();
    }

    void insertMembership(UUID tenantId, String kind, UUID userId, String role) {
        jdbc.sql("INSERT INTO tenant_membership (id, tenant_id, tenant_kind, user_id, role, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?)")
                .param(UUID.randomUUID()).param(tenantId).param(kind).param(userId).param(role)
                .param(DataOrigin.SYNTHETIC).update();
    }

    void revokePendingInvitations(UUID userId, Instant now) {
        jdbc.sql("UPDATE account_invitation SET revoked_at = ? WHERE user_id = ? AND used_at IS NULL AND revoked_at IS NULL")
                .param(utc(now)).param(userId).update();
    }

    void insertInvitation(UUID userId, UUID tenantId, String tokenHash, Instant expiresAt, UUID adminId) {
        jdbc.sql("INSERT INTO account_invitation (id, user_id, tenant_id, token_hash, expires_at, created_by, data_origin) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)")
                .param(UUID.randomUUID()).param(userId).param(tenantId).param(tokenHash).param(utc(expiresAt))
                .param(adminId).param(DataOrigin.SYNTHETIC).update();
    }

    /** Cambia el estado si el actual es uno de {@code from}. VERIFIED fija verified_at; SUSPENDED la conserva. */
    boolean changeTenantStatus(UUID id, List<String> from, String to, Instant now) {
        return jdbc.sql("""
                        UPDATE tenant
                           SET status = :to,
                               verified_at = CASE WHEN CAST(:to AS text) = 'VERIFIED' THEN coalesce(verified_at, :now)
                                                  WHEN status = 'VERIFIED' THEN coalesce(verified_at, :now)
                                                  ELSE verified_at END
                         WHERE id = :id AND status IN (:from)""")
                .param("to", to).param("now", utc(now)).param("id", id).param("from", from).update() == 1;
    }

    /** Cambia el plan simulado (6c) si es distinto del actual. */
    boolean changeTenantPlan(UUID id, String plan) {
        return jdbc.sql("UPDATE tenant SET plan = :plan WHERE id = :id AND kind = 'BOOKSTORE' AND plan <> :plan")
                .param("plan", plan).param("id", id).update() == 1;
    }

    /** Tenant de la membresia del usuario (para auditar en su bitacora), si la tiene. */
    Optional<UUID> tenantOfUser(UUID userId) {
        return jdbc.sql("SELECT tenant_id FROM tenant_membership WHERE user_id = ? ORDER BY created_at LIMIT 1")
                .param(userId).query(UUID.class).optional();
    }

    record ManagedUser(UUID id, String status, boolean platformAdmin) {
    }

    Optional<ManagedUser> findUser(UUID userId) {
        return jdbc.sql("SELECT id, status, platform_role IS NOT NULL AS admin FROM app_user WHERE id = ?")
                .param(userId)
                .query((rs, n) -> new ManagedUser(rs.getObject("id", UUID.class), rs.getString("status"),
                        rs.getBoolean("admin")))
                .optional();
    }

    boolean setUserStatus(UUID userId, String from, String to) {
        return jdbc.sql("UPDATE app_user SET status = ? WHERE id = ? AND status = ? AND platform_role IS NULL")
                .param(to).param(userId).param(from).update() == 1;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    private static String escapeLike(String raw) {
        return raw.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
