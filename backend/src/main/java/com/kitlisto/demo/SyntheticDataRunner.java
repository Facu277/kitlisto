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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Crea 2 librerias ficticias con un OWNER y un STAFF cada una y algunos productos, y 2 instituciones ficticias
 * (una VERIFIED con listas publicadas y en borrador, otra PENDING) con su INSTITUTION_ADMIN, todo con
 * {@code data_origin='synthetic'} y emails {@code @example.test}, y un admin de plataforma sintetico.
 *
 * <p>Solo corre en los perfiles local y demo (nunca si `test` esta activo, aunque se combine) y SOLO si existe {@code KITLISTO_SEED_PASSWORD} (minimo 12 caracteres).
 * La contrasena nunca se registra. Idempotente: si el OWNER de una libreria ya existe, esa libreria se omite
 * (cada libreria se crea en una sola transaccion, todo o nada).
 */
@Component
@Profile({"local", "demo"})
class SyntheticDataRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SyntheticDataRunner.class);
    private static final String PRO_SLUG = "libreria-ejemplo-norte";
    static final int MIN_PASSWORD_LENGTH = 12;
    /** Admin de plataforma sintetico (6a): sin membresia; configura el segundo factor en su primer ingreso. */
    static final String ADMIN_EMAIL = "admin@example.test";

    record SeedProduct(String sku, String name, String description, String price, String category, String brand) {
    }

    record SeedStore(String name, String addressLine, String city, String province, String pickupNotes) {
    }

    record SeedBookstore(String name, String slug, String ownerEmail, String ownerName, String staffEmail,
                         String staffName, List<SeedProduct> products, List<SeedStore> stores) {
    }

    static final List<SeedBookstore> BOOKSTORES = List.of(
            new SeedBookstore("Librería Ejemplo Norte", "libreria-ejemplo-norte",
                    "owner.norte@example.test", "Propietario Norte (ficticio)",
                    "staff.norte@example.test", "Empleado Norte (ficticio)",
                    List.of(new SeedProduct("NOR-CUA-001", "Cuaderno A4 rayado 80 hojas", "Producto ficticio", "2500.00",
                                    "CUADERNOS", "Marca Ficticia Uno"),
                            new SeedProduct("NOR-LAP-002", "Caja de lápices de colores x12", "Producto ficticio", "3200.50",
                                    "ARTE", "Marca Ficticia Dos"),
                            new SeedProduct("NOR-MOC-003", "Mochila escolar", "Producto ficticio", "18900.00", "OTROS", null)),
                    List.of(new SeedStore("Sucursal Centro (ficticia)", "Calle Ficticia 123", "Ciudad Ejemplo",
                                    "JUJUY", "Retiro de lunes a viernes de 9 a 18 (horario ficticio)"),
                            new SeedStore("Sucursal Barrio Norte (ficticia)", "Avenida Inventada 456", "Ciudad Ejemplo",
                                    "JUJUY", null))),
            new SeedBookstore("Librería Ejemplo Sur", "libreria-ejemplo-sur",
                    "owner.sur@example.test", "Propietario Sur (ficticio)",
                    "staff.sur@example.test", "Empleado Sur (ficticio)",
                    List.of(new SeedProduct("SUR-CUA-001", "Cuaderno universitario 100 hojas", "Producto ficticio", "3100.00",
                                    "CUADERNOS", "Marca Ficticia Uno"),
                            new SeedProduct("SUR-GEO-002", "Set de geometría", "Producto ficticio", "2750.00",
                                    "GEOMETRIA", "Marca Ficticia Tres"),
                            new SeedProduct("SUR-CAR-003", "Carpeta N°3 con anillos", "Producto ficticio", "4300.00",
                                    "PAPELERIA", null)),
                    List.of(new SeedStore("Local Principal (ficticio)", "Pasaje Imaginario 789", "Villa Ejemplo",
                            "SALTA", "Retiro con número de pedido (ficticio)"))));

    record SeedGrade(String level, String name, int sortOrder) {
    }

    record SeedItem(String category, String description, int quantity, boolean mandatory) {
    }

    record SeedList(int year, String gradeName, String division, boolean publish, List<SeedItem> items) {
    }

    record SeedInstitution(String name, String slug, String status, String adminEmail, String adminName,
                           List<Integer> years, List<SeedGrade> grades, List<SeedList> lists) {
    }

    private static final List<SeedItem> SALA_ITEMS = List.of(
            new SeedItem("ARTE", "Témperas x6 colores", 1, true),
            new SeedItem("PAPELERIA", "Block de hojas de colores N°5", 2, true),
            new SeedItem("ARTE", "Plastilina x10 barras", 1, false));
    private static final List<SeedItem> PRIMERO_ITEMS = List.of(
            new SeedItem("CUADERNOS", "Cuaderno tapa dura 48 hojas rayado", 2, true),
            new SeedItem("ESCRITURA", "Lápiz negro HB", 3, true),
            new SeedItem("ESCRITURA", "Goma de borrar blanca", 1, true),
            new SeedItem("GEOMETRIA", "Regla de 20 cm", 1, false));

    /** Una institucion VERIFIED (puede publicar) y otra PENDING (para probar el rechazo de publicacion). */
    static final List<SeedInstitution> INSTITUTIONS = List.of(
            new SeedInstitution("Escuela Ejemplo Norte (ficticia)", "escuela-ejemplo-norte", "VERIFIED",
                    "admin.escuela.norte@example.test", "Administración Escuela Norte (ficticia)",
                    List.of(2026, 2027),
                    List.of(new SeedGrade("INICIAL", "Sala de 3", 3), new SeedGrade("INICIAL", "Sala de 4", 4),
                            new SeedGrade("INICIAL", "Sala de 5", 5), new SeedGrade("PRIMARIO", "1.er grado", 1),
                            new SeedGrade("PRIMARIO", "2.º grado", 2)),
                    List.of(new SeedList(2027, "Sala de 4", null, true, SALA_ITEMS),
                            new SeedList(2027, "1.er grado", "A", true, PRIMERO_ITEMS),
                            new SeedList(2027, "1.er grado", "B", false, PRIMERO_ITEMS))),
            new SeedInstitution("Jardín Ejemplo Sur (ficticio)", "jardin-ejemplo-sur", "PENDING",
                    "admin.jardin.sur@example.test", "Administración Jardín Sur (ficticio)",
                    List.of(2027),
                    List.of(new SeedGrade("INICIAL", "Sala de 5", 5)),
                    List.of(new SeedList(2027, "Sala de 5", null, false, SALA_ITEMS))));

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
                tx.executeWithoutResult(status -> backfillStores(bookstore));
                continue;
            }
            tx.executeWithoutResult(status -> create(bookstore));
            log.info("Libreria sintetica '{}' creada", bookstore.slug());
        }
        if (emailExists(ADMIN_EMAIL)) {
            log.info("Admin de plataforma sintetico ya existe: se omite");
        } else {
            tx.executeWithoutResult(status -> jdbc.sql("INSERT INTO app_user (id, email, password_hash, display_name, "
                            + "status, platform_role, data_origin) VALUES (?, ?, ?, ?, 'ACTIVE', 'PLATFORM_ADMIN', ?)")
                    .param(UUID.randomUUID()).param(ADMIN_EMAIL).param(encoder.encode(seedPassword))
                    .param("Administración KitListo (ficticia)").param(DataOrigin.SYNTHETIC).update());
            log.info("Admin de plataforma sintetico creado (debe configurar el segundo factor al entrar)");
        }
        for (SeedInstitution institution : INSTITUTIONS) {
            if (emailExists(institution.adminEmail())) {
                log.info("Institucion sintetica '{}' ya existe: se omite", institution.slug());
                continue;
            }
            tx.executeWithoutResult(status -> create(institution));
            log.info("Institucion sintetica '{}' creada", institution.slug());
        }
    }

    private void create(SeedInstitution institution) {
        UUID tenantId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();
        rls.bindTenant(tenantId, adminId);

        insertUser(adminId, institution.adminEmail(), institution.adminName());
        jdbc.sql("INSERT INTO tenant (id, name, slug, kind, status, data_origin) VALUES (?, ?, ?, 'INSTITUTION', ?, ?)")
                .param(tenantId).param(institution.name()).param(institution.slug()).param(institution.status())
                .param(DataOrigin.SYNTHETIC).update();
        jdbc.sql("INSERT INTO tenant_membership (id, tenant_id, tenant_kind, user_id, role, data_origin) "
                        + "VALUES (?, ?, 'INSTITUTION', ?, 'INSTITUTION_ADMIN', ?)")
                .param(UUID.randomUUID()).param(tenantId).param(adminId).param(DataOrigin.SYNTHETIC).update();

        Map<Integer, UUID> years = new HashMap<>();
        for (int year : institution.years()) {
            UUID id = UUID.randomUUID();
            jdbc.sql("INSERT INTO academic_year (id, tenant_id, year, data_origin) VALUES (?, ?, ?, ?)")
                    .param(id).param(tenantId).param(year).param(DataOrigin.SYNTHETIC).update();
            years.put(year, id);
        }
        Map<String, UUID> grades = new HashMap<>();
        for (SeedGrade grade : institution.grades()) {
            UUID id = UUID.randomUUID();
            jdbc.sql("INSERT INTO grade (id, tenant_id, level, name, sort_order, data_origin) VALUES (?, ?, ?, ?, ?, ?)")
                    .param(id).param(tenantId).param(grade.level()).param(grade.name()).param(grade.sortOrder())
                    .param(DataOrigin.SYNTHETIC).update();
            grades.put(grade.name(), id);
        }
        for (SeedList list : institution.lists()) {
            UUID listId = UUID.randomUUID();
            UUID versionId = UUID.randomUUID();
            jdbc.sql("INSERT INTO school_list (id, tenant_id, academic_year_id, grade_id, division, status, data_origin) "
                            + "VALUES (?, ?, ?, ?, ?, 'ACTIVE', ?)")
                    .param(listId).param(tenantId).param(years.get(list.year())).param(grades.get(list.gradeName()))
                    .param(list.division()).param(DataOrigin.SYNTHETIC).update();
            jdbc.sql("INSERT INTO school_list_version (id, tenant_id, list_id, version_number, status, data_origin) "
                            + "VALUES (?, ?, ?, 1, 'DRAFT', ?)")
                    .param(versionId).param(tenantId).param(listId).param(DataOrigin.SYNTHETIC).update();
            int position = 1;
            for (SeedItem item : list.items()) {
                jdbc.sql("INSERT INTO school_list_item (id, tenant_id, version_id, position, category, description, "
                                + "quantity, mandatory, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                        .param(UUID.randomUUID()).param(tenantId).param(versionId).param(position++)
                        .param(item.category()).param(item.description()).param(item.quantity())
                        .param(item.mandatory()).param(DataOrigin.SYNTHETIC).update();
            }
            if (list.publish()) {
                jdbc.sql("UPDATE school_list_version SET status = 'PUBLISHED', published_at = now(), published_by = ? "
                                + "WHERE id = ? AND tenant_id = ?")
                        .param(adminId).param(versionId).param(tenantId).update();
            }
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
        // Plan simulado (6c): la libreria norte queda en PRO para mostrar el pago online en la demo.
        String plan = PRO_SLUG.equals(bookstore.slug()) ? "PRO" : "BASICO";
        jdbc.sql("INSERT INTO tenant (id, name, slug, status, plan, data_origin) VALUES (?, ?, ?, 'VERIFIED', ?, ?)")
                .param(tenantId).param(bookstore.name()).param(bookstore.slug()).param(plan)
                .param(DataOrigin.SYNTHETIC).update();
        insertMembership(tenantId, ownerId, "BOOKSTORE_OWNER");
        insertMembership(tenantId, staffId, "BOOKSTORE_STAFF");
        for (SeedProduct product : bookstore.products()) {
            jdbc.sql("INSERT INTO product (id, tenant_id, sku, name, description, category, brand, price, currency, "
                            + "status, data_origin) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ARS', 'ACTIVE', ?) "
                            + "ON CONFLICT (tenant_id, sku) DO NOTHING")
                    .param(UUID.randomUUID()).param(tenantId).param(product.sku()).param(product.name())
                    .param(product.description()).param(product.category()).param(product.brand())
                    .param(new BigDecimal(product.price())).param(DataOrigin.SYNTHETIC)
                    .update();
        }
        insertStores(tenantId, bookstore.stores());
    }

    private void insertStores(UUID tenantId, List<SeedStore> stores) {
        for (SeedStore store : stores) {
            jdbc.sql("INSERT INTO store (id, tenant_id, name, address_line, city, province, pickup_notes, data_origin) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?)")
                    .param(UUID.randomUUID()).param(tenantId).param(store.name()).param(store.addressLine())
                    .param(store.city()).param(store.province()).param(store.pickupNotes()).param(DataOrigin.SYNTHETIC)
                    .update();
        }
    }

    /**
     * Librerias sembradas antes de que existieran las sucursales: les agrega las sucursales ficticias si no tienen
     * ninguna (idempotente). Solo toca tenants sinteticos con el slug del seed.
     */
    private void backfillStores(SeedBookstore bookstore) {
        UUID ownerId = jdbc.sql("SELECT id FROM app_user WHERE lower(email) = ? AND data_origin = ?")
                .param(bookstore.ownerEmail().toLowerCase(java.util.Locale.ROOT)).param(DataOrigin.SYNTHETIC)
                .query(UUID.class).optional().orElse(null);
        if (ownerId == null) {
            return;
        }
        rls.bindUser(ownerId);
        UUID tenantId = jdbc.sql("SELECT tenant_id FROM tenant_membership WHERE user_id = ? AND role = 'BOOKSTORE_OWNER'")
                .param(ownerId).query(UUID.class).optional().orElse(null);
        if (tenantId == null) {
            return;
        }
        rls.bindTenant(tenantId, ownerId);
        boolean synthetic = jdbc.sql("SELECT count(*) FROM tenant WHERE id = ? AND slug = ? AND data_origin = ?")
                .param(tenantId).param(bookstore.slug()).param(DataOrigin.SYNTHETIC).query(Long.class).single() == 1;
        long existing = jdbc.sql("SELECT count(*) FROM store WHERE tenant_id = ?").param(tenantId)
                .query(Long.class).single();
        if (synthetic && existing == 0) {
            insertStores(tenantId, bookstore.stores());
            log.info("Sucursales sinteticas agregadas a '{}'", bookstore.slug());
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
