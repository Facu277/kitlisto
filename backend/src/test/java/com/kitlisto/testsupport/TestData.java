package com.kitlisto.testsupport;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

/**
 * Fixtures sinteticos creados como superusuario (ignora RLS). Cada llamada usa sufijos unicos para que las pruebas
 * puedan compartir la misma base sin pisarse.
 */
public final class TestData {

    public static final String PASSWORD = "Contrasena-Sintetica-123";

    public record User(UUID id, String email) {
    }

    public record Bookstore(UUID tenantId, String slug, User owner, User staff) {
    }

    private final JdbcTemplate admin;
    private final String passwordHash;

    /** @param passwordHash hash ya codificado de {@link #PASSWORD} con el PasswordEncoder de la aplicacion */
    public TestData(JdbcTemplate admin, String passwordHash) {
        this.admin = admin;
        this.passwordHash = passwordHash;
    }

    public Bookstore createBookstore() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID tenantId = UUID.randomUUID();
        String slug = "libreria-test-" + suffix;
        admin.update("INSERT INTO tenant (id, name, slug, status, data_origin) VALUES (?, ?, ?, 'VERIFIED', 'synthetic')",
                tenantId, "Libreria Test " + suffix, slug);
        User owner = createUser("owner-" + suffix + "@example.test", "ACTIVE");
        User staff = createUser("staff-" + suffix + "@example.test", "ACTIVE");
        addMembership(tenantId, owner.id(), "BOOKSTORE_OWNER");
        addMembership(tenantId, staff.id(), "BOOKSTORE_STAFF");
        return new Bookstore(tenantId, slug, owner, staff);
    }

    public User createUser(String email, String status) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO app_user (id, email, password_hash, display_name, status, data_origin) "
                + "VALUES (?, ?, ?, ?, ?, 'synthetic')", id, email, passwordHash, "Usuario de prueba", status);
        return new User(id, email);
    }

    public void addMembership(UUID tenantId, UUID userId, String role) {
        admin.update("INSERT INTO tenant_membership (id, tenant_id, user_id, role, data_origin) "
                + "VALUES (?, ?, ?, ?, 'synthetic')", UUID.randomUUID(), tenantId, userId, role);
    }

    public record Institution(UUID tenantId, String slug, User admin) {
    }

    /** Institucion ficticia con un INSTITUTION_ADMIN. {@code status}: PENDING, VERIFIED o SUSPENDED. */
    public Institution createInstitution(String status) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        UUID tenantId = UUID.randomUUID();
        String slug = "escuela-test-" + suffix;
        admin.update("INSERT INTO tenant (id, name, slug, kind, status, data_origin) "
                + "VALUES (?, ?, ?, 'INSTITUTION', ?, 'synthetic')", tenantId, "Escuela Test " + suffix, slug, status);
        User institutionAdmin = createUser("admin-" + suffix + "@example.test", "ACTIVE");
        admin.update("INSERT INTO tenant_membership (id, tenant_id, tenant_kind, user_id, role, data_origin) "
                + "VALUES (?, ?, 'INSTITUTION', ?, 'INSTITUTION_ADMIN', 'synthetic')", UUID.randomUUID(), tenantId,
                institutionAdmin.id());
        return new Institution(tenantId, slug, institutionAdmin);
    }

    public UUID createAcademicYear(UUID tenantId, int year) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO academic_year (id, tenant_id, year, data_origin) VALUES (?, ?, ?, 'synthetic')",
                id, tenantId, year);
        return id;
    }

    public UUID createGrade(UUID tenantId, String level, String name) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO grade (id, tenant_id, level, name, data_origin) VALUES (?, ?, ?, ?, 'synthetic')",
                id, tenantId, level, name);
        return id;
    }

    /** Lista con una version 1 y un item; {@code publish} la deja PUBLISHED. Devuelve {listId, versionId}. */
    public UUID[] createList(UUID tenantId, UUID yearId, UUID gradeId, String division, boolean publish) {
        UUID listId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();
        admin.update("INSERT INTO school_list (id, tenant_id, academic_year_id, grade_id, division, data_origin) "
                + "VALUES (?, ?, ?, ?, ?, 'synthetic')", listId, tenantId, yearId, gradeId, division);
        admin.update("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, data_origin) "
                + "VALUES (?, ?, ?, 1, 'synthetic')", versionId, tenantId, listId);
        admin.update("INSERT INTO school_list_item (tenant_id, version_id, position, category, description, quantity, "
                + "mandatory, data_origin) VALUES (?, ?, 1, 'CUADERNOS', 'Cuaderno ficticio', 2, true, 'synthetic')",
                tenantId, versionId);
        if (publish) {
            admin.update("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now() WHERE id = ?", versionId);
        }
        return new UUID[] {listId, versionId};
    }

    public UUID createProduct(UUID tenantId, String sku, String name) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO product (id, tenant_id, sku, name, price, data_origin) "
                + "VALUES (?, ?, ?, ?, 1000.00, 'synthetic')", id, tenantId, sku, name);
        return id;
    }
}
