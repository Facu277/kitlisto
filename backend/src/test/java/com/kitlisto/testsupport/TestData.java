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

    public UUID createProduct(UUID tenantId, String sku, String name) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO product (id, tenant_id, sku, name, price, data_origin) "
                + "VALUES (?, ?, ?, ?, 1000.00, 'synthetic')", id, tenantId, sku, name);
        return id;
    }
}
