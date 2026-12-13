package com.kitlisto.demo;

import com.kitlisto.shared.DataOrigin;
import com.kitlisto.tenancy.RlsSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Crea 2 librerias ficticias con un OWNER y un STAFF cada una y algunos productos, todo con
 * {@code data_origin='synthetic'} y emails {@code @example.test}.
 *
 * <p>Solo corre en los perfiles local y demo (nunca si `test` esta activo, aunque se combine) y SOLO si existe {@code KITLISTO_SEED_PASSWORD} (minimo 12 caracteres).
 * La contrasena nunca se registra. Idempotente: si el OWNER de una libreria ya existe, esa libreria se omite
 * (cada libreria se crea en una sola transaccion, todo o nada).
 */
@Component
@Profile({"local", "demo"})
class SyntheticDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SyntheticDataRunner.class);
    static final int MIN_PASSWORD_LENGTH = 12;

    record SeedProduct(String sku, String name, String description, String price) {
    }

    record SeedBookstore(String name, String slug, String ownerEmail, String ownerName, String staffEmail,
                         String staffName, List<SeedProduct> products) {
    }

    static final List<SeedBookstore> BOOKSTORES = List.of(
            new SeedBookstore("Librería Ejemplo Norte", "libreria-ejemplo-norte",
                    "owner.norte@example.test", "Propietario Norte (ficticio)",
                    "staff.norte@example.test", "Empleado Norte (ficticio)",
                    List.of(new SeedProduct("NOR-CUA-001", "Cuaderno A4 rayado 80 hojas", "Producto ficticio", "2500.00"),
                            new SeedProduct("NOR-LAP-002", "Caja de lápices de colores x12", "Producto ficticio", "3200.50"),
                            new SeedProduct("NOR-MOC-003", "Mochila escolar", "Producto ficticio", "18900.00"))),
            new SeedBookstore("Librería Ejemplo Sur", "libreria-ejemplo-sur",
                    "owner.sur@example.test", "Propietario Sur (ficticio)",
                    "staff.sur@example.test", "Empleado Sur (ficticio)",
                    List.of(new SeedProduct("SUR-CUA-001", "Cuaderno universitario 100 hojas", "Producto ficticio", "3100.00"),
                            new SeedProduct("SUR-GEO-002", "Set de geometría", "Producto ficticio", "2750.00"),
                            new SeedProduct("SUR-CAR-003", "Carpeta N°3 con anillos", "Producto ficticio", "4300.00"))));

    private final JdbcClient jdbc;
    private final RlsSession rls;
    private final PasswordEncoder encoder;
    private final TransactionTemplate tx;
    private final String seedPassword;
    private final Environment environment;

    SyntheticDataRunner(JdbcClient jdbc, RlsSession rls, PasswordEncoder encoder, PlatformTransactionManager tm,
                        @Value("${kitlisto.seed.password:}") String seedPassword, Environment environment) {
        this.environment = environment;
        this.jdbc = jdbc;
        this.rls = rls;
        this.encoder = encoder;
        this.tx = new TransactionTemplate(tm);
        this.seedPassword = seedPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (environment.acceptsProfiles(Profiles.of("test"))) {
            // Las pruebas crean sus propios fixtures: nunca se siembra si el perfil test esta activo, aunque se combine.
            log.warn("Datos sinteticos omitidos: el perfil test esta activo");
            return;
        }
        if (seedPassword == null || seedPassword.isBlank()) {
            log.info("Datos sinteticos omitidos: KITLISTO_SEED_PASSWORD no esta definida");
            return;
        }
        if (seedPassword.length() < MIN_PASSWORD_LENGTH) {
            log.warn("Datos sinteticos omitidos: KITLISTO_SEED_PASSWORD debe tener al menos {} caracteres", MIN_PASSWORD_LENGTH);
            return;
        }
        for (SeedBookstore bookstore : BOOKSTORES) {
            if (emailExists(bookstore.ownerEmail())) {
                log.info("Libreria sintetica '{}' ya existe: se omite", bookstore.slug());
                continue;
            }
            tx.executeWithoutResult(status -> create(bookstore));
            log.info("Libreria sintetica '{}' creada", bookstore.slug());
        }
    }

    private boolean emailExists(String email) {
        return jdbc.sql("SELECT count(*) FROM app_user WHERE lower(email) = ?").param(email.toLowerCase())
                .query(Long.class).single() > 0;
    }

    private void create(SeedBookstore bookstore) {
        UUID tenantId = UUID.randomUUID();
        UUID ownerId = UUID.randomUUID();
        UUID staffId = UUID.randomUUID();
        rls.bindTenant(tenantId, ownerId);

        insertUser(ownerId, bookstore.ownerEmail(), bookstore.ownerName());
        insertUser(staffId, bookstore.staffEmail(), bookstore.staffName());
        jdbc.sql("INSERT INTO tenant (id, name, slug, status, data_origin) VALUES (?, ?, ?, 'VERIFIED', ?)")
                .param(tenantId).param(bookstore.name()).param(bookstore.slug()).param(DataOrigin.SYNTHETIC).update();
        insertMembership(tenantId, ownerId, "BOOKSTORE_OWNER");
        insertMembership(tenantId, staffId, "BOOKSTORE_STAFF");
        for (SeedProduct product : bookstore.products()) {
            jdbc.sql("INSERT INTO product (id, tenant_id, sku, name, description, price, currency, status, data_origin) "
                            + "VALUES (?, ?, ?, ?, ?, ?, 'ARS', 'ACTIVE', ?) ON CONFLICT (tenant_id, sku) DO NOTHING")
                    .param(UUID.randomUUID()).param(tenantId).param(product.sku()).param(product.name())
                    .param(product.description()).param(new BigDecimal(product.price())).param(DataOrigin.SYNTHETIC)
                    .update();
        }
    }

    private void insertUser(UUID id, String email, String displayName) {
        jdbc.sql("INSERT INTO app_user (id, email, password_hash, display_name, status, data_origin) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE', ?)")
                .param(id).param(email).param(encoder.encode(seedPassword)).param(displayName)
                .param(DataOrigin.SYNTHETIC).update();
    }

    private void insertMembership(UUID tenantId, UUID userId, String role) {
        jdbc.sql("INSERT INTO tenant_membership (id, tenant_id, user_id, role, data_origin) VALUES (?, ?, ?, ?, ?)")
                .param(UUID.randomUUID()).param(tenantId).param(userId).param(role).param(DataOrigin.SYNTHETIC).update();
    }
}
