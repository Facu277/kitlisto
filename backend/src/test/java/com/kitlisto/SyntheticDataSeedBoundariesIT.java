package com.kitlisto;

import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.PostgresTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Limites de la carga de datos sinteticos: contrasena en blanco o de 11/12 caracteres, perfil demo, usuario previo que
 * no debe pisarse y atomicidad por libreria. Cada prueba limpia SUS datos para no alterar SyntheticDataRunnerIT
 * (que espera una base sin librerias de ejemplo al empezar).
 */
@ExtendWith(OutputCaptureExtension.class)
class SyntheticDataSeedBoundariesIT {

    private static final String SEED_EMAILS = "('owner.norte@example.test','staff.norte@example.test',"
            + "'owner.sur@example.test','staff.sur@example.test')";
    private final JdbcTemplate admin = PostgresTestSupport.adminJdbc();

    private ConfigurableApplicationContext start(String profile, String... extra) {
        return new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles(profile).run(PostgresTestSupport.argumentArray(extra));
    }

    private int seededTenants() {
        return admin.queryForObject("SELECT count(*) FROM tenant WHERE slug LIKE 'libreria-ejemplo-%'", Integer.class);
    }

    private void cleanSeed() {
        if (Boolean.TRUE.equals(admin.queryForObject("SELECT to_regclass('public.app_user') IS NULL", Boolean.class))) {
            return; // todavia no se migro la base
        }
        String tenants = "SELECT id FROM tenant WHERE slug LIKE 'libreria-ejemplo-%'";
        String users = "SELECT id FROM app_user WHERE email IN " + SEED_EMAILS;
        admin.update("DELETE FROM audit_log WHERE tenant_id IN (" + tenants + ") OR actor_user_id IN (" + users + ")");
        admin.update("DELETE FROM spring_session WHERE principal_name IN (SELECT id::text FROM app_user WHERE email IN " + SEED_EMAILS + ")");
        admin.update("DELETE FROM product WHERE tenant_id IN (" + tenants + ")");
        admin.update("DELETE FROM store WHERE tenant_id IN (" + tenants + ")");
        admin.update("DELETE FROM tenant_membership WHERE tenant_id IN (" + tenants + ") OR user_id IN (" + users + ")");
        admin.update("DELETE FROM tenant WHERE slug LIKE 'libreria-ejemplo-%'");
        admin.update("DELETE FROM app_user WHERE email IN " + SEED_EMAILS);
    }

    @BeforeEach
    @AfterEach
    void clean() {
        cleanSeed();
    }

    @Test
    void blankAndShortPasswordsSeedNothingAndTwelveCharactersIsTheMinimum(CapturedOutput output) {
        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=   ")) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).as("contrasena en blanco").isZero();

        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=Once-11-chr")) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).as("11 caracteres").isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM app_user WHERE email IN " + SEED_EMAILS, Integer.class)).isZero();

        String twelve = "Doce-12-char";
        assertThat(twelve).hasSize(12);
        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=" + twelve)) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).as("12 caracteres").isEqualTo(2);
        assertThat(admin.queryForObject("SELECT count(DISTINCT password_hash) FROM app_user WHERE email IN " + SEED_EMAILS,
                Integer.class)).as("hash con sal propia por usuario").isEqualTo(4);
        assertThat(output.getAll()).doesNotContain(twelve).doesNotContain("Once-11-chr");
    }

    @Test
    void demoProfileSeedsOnlyWithPasswordAndEverythingIsSynthetic(CapturedOutput output) {
        try (ConfigurableApplicationContext context = start("demo")) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).as("demo sin contrasena").isZero();

        String password = "Demo-Sintetica-4321";
        try (ConfigurableApplicationContext context = start("demo", "--kitlisto.seed.password=" + password)) {
            assertThat(seededTenants()).isEqualTo(2);
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            ApiClient owner = new ApiClient(port);
            assertThat(owner.login("owner.sur@example.test", password).status()).isEqualTo(200);
            assertThat(owner.get("/api/v1/bookstore/catalog/products").json().get("totalElements").asInt()).isEqualTo(3);
            // Cada usuario sembrado solo ve su libreria.
            assertThat(owner.get("/api/v1/auth/me").json().get("tenant").get("slug").asString()).isEqualTo("libreria-ejemplo-sur");
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM app_user WHERE email IN " + SEED_EMAILS + " AND data_origin <> 'synthetic'",
                Integer.class)).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM app_user WHERE email IN " + SEED_EMAILS + " AND email NOT LIKE '%@example.test'",
                Integer.class)).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM product p JOIN tenant t ON t.id = p.tenant_id "
                + "WHERE t.slug LIKE 'libreria-ejemplo-%' AND (p.data_origin <> 'synthetic' OR p.currency <> 'ARS')", Integer.class)).isZero();
        assertThat(output.getAll()).doesNotContain(password);
    }

    @Test
    void aPreexistingSeedUserIsNeverOverwrittenAndItsBookstoreIsSkipped() {
        UUID previous = UUID.randomUUID();
        admin.update("INSERT INTO app_user (id, email, password_hash, display_name, status, data_origin) "
                + "VALUES (?, 'owner.norte@example.test', 'hash-previo-intacto', 'Previo', 'ACTIVE', 'synthetic')", previous);

        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=Semilla-Sintetica-77")) {
            assertThat(context.isRunning()).isTrue();
        }

        assertThat(admin.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, previous))
                .isEqualTo("hash-previo-intacto");
        assertThat(admin.queryForObject("SELECT count(*) FROM tenant WHERE slug = 'libreria-ejemplo-norte'", Integer.class))
                .as("la libreria cuyo propietario ya existe se omite").isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM tenant WHERE slug = 'libreria-ejemplo-sur'", Integer.class)).isEqualTo(1);
    }

    @Test
    void aFailingBookstoreIsRolledBackCompletelyAndLeavesNoOrphans() {
        // Una libreria previa con el slug de 'sur' (sin su propietario) hace fallar el INSERT de tenant dentro de la transaccion.
        admin.update("INSERT INTO tenant (id, name, slug, status, data_origin) VALUES (?, 'Previa', 'libreria-ejemplo-sur', 'VERIFIED', 'synthetic')",
                UUID.randomUUID());

        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=Semilla-Sintetica-88")) {
            assertThat(context.isRunning()).isTrue();
        } catch (RuntimeException startupAbortedByTheFailingSeed) {
            // Abortar el arranque ante un fallo de datos demo es admisible; lo que importa es la atomicidad de abajo.
        }

        assertThat(admin.queryForObject("SELECT count(*) FROM app_user WHERE email IN ('owner.sur@example.test','staff.sur@example.test')",
                Integer.class)).as("sin usuarios huerfanos de la libreria fallida").isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE sku LIKE 'SUR-%'", Integer.class)).isZero();
    }
}
