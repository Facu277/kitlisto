package com.kitlisto;

import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.PostgresTestSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Usuarios sinteticos: solo local/demo, solo con KITLISTO_SEED_PASSWORD, idempotente y sin registrar la contrasena. */
@ExtendWith(OutputCaptureExtension.class)
class SyntheticDataRunnerIT {

    private static final String SEED_PASSWORD = "Semilla-Sintetica-Unica-987";
    private final JdbcTemplate admin = PostgresTestSupport.adminJdbc();

    private ConfigurableApplicationContext start(String profile, String... extra) {
        return new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles(profile).run(PostgresTestSupport.argumentArray(extra));
    }

    private int seededTenants() {
        return admin.queryForObject("SELECT count(*) FROM tenant WHERE slug IN ('libreria-ejemplo-norte','libreria-ejemplo-sur')",
                Integer.class);
    }

    @Test
    void seedsOnlyWhenPasswordExistsInLocalOrDemoAndIsIdempotent(CapturedOutput output) {
        // 1) Perfil test (sin runner) aunque haya contrasena: nada.
        try (ConfigurableApplicationContext context = start("test", "--kitlisto.seed.password=" + SEED_PASSWORD)) {
            assertThat(context.getBeansOfType(
                    org.springframework.boot.ApplicationRunner.class).keySet()).noneMatch(n -> n.contains("syntheticDataRunner"));
        }
        assertThat(seededTenants()).isZero();

        // 2) Local sin contrasena: nada.
        try (ConfigurableApplicationContext context = start("local")) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).isZero();

        // 3) Contrasena demasiado corta: nada.
        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=corta")) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).isZero();

        // 4) Local con contrasena: 2 librerias, 4 usuarios, productos; todo sintetico.
        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=" + SEED_PASSWORD)) {
            assertThat(seededTenants()).isEqualTo(2);
            assertThat(admin.queryForObject(
                    "SELECT count(*) FROM app_user WHERE email LIKE '%@example.test' AND email ~ '^(owner|staff)\\.(norte|sur)@'",
                    Integer.class)).isEqualTo(4);
            assertThat(admin.queryForObject("""
                    SELECT count(*) FROM tenant_membership m JOIN tenant t ON t.id = m.tenant_id
                     WHERE t.slug LIKE 'libreria-ejemplo-%' AND m.role = 'BOOKSTORE_OWNER'""", Integer.class)).isEqualTo(2);
            assertThat(admin.queryForObject("""
                    SELECT count(*) FROM product p JOIN tenant t ON t.id = p.tenant_id
                     WHERE t.slug LIKE 'libreria-ejemplo-%' AND p.data_origin = 'synthetic' AND p.currency = 'ARS'""",
                    Integer.class)).isEqualTo(6);
            assertThat(admin.queryForObject("""
                    SELECT count(*) FROM (
                      SELECT data_origin FROM tenant WHERE slug LIKE 'libreria-ejemplo-%'
                      UNION ALL SELECT data_origin FROM app_user WHERE email LIKE '%.norte@example.test' OR email LIKE '%.sur@example.test'
                      UNION ALL SELECT m.data_origin FROM tenant_membership m JOIN tenant t ON t.id = m.tenant_id WHERE t.slug LIKE 'libreria-ejemplo-%'
                    ) x WHERE data_origin <> 'synthetic'""", Integer.class)).isZero();
            assertThat(admin.queryForObject(
                    "SELECT password_hash FROM app_user WHERE email = 'owner.norte@example.test'", String.class))
                    .startsWith("{argon2id-v1}").doesNotContain(SEED_PASSWORD);

            // Los usuarios sembrados pueden iniciar sesion y respetan los roles.
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            ApiClient owner = new ApiClient(port);
            assertThat(owner.login("owner.norte@example.test", SEED_PASSWORD).json().get("tenant").get("name").asString())
                    .isEqualTo("Librería Ejemplo Norte");
            assertThat(owner.get("/api/v1/bookstore/catalog/products").json().get("totalElements").asInt()).isEqualTo(3);
            ApiClient staff = new ApiClient(port);
            assertThat(staff.login("staff.sur@example.test", SEED_PASSWORD).status()).isEqualTo(200);
            assertThat(staff.postJson("/api/v1/bookstore/catalog/products",
                    "{\"sku\":\"X-1\",\"name\":\"X\",\"price\":1}").status()).isEqualTo(403);
            assertThat(staff.get("/api/v1/bookstore/stores").json()).as("sucursales de Sur").hasSize(1);
            assertThat(owner.get("/api/v1/bookstore/catalog/products?category=CUADERNOS").json()
                    .get("totalElements").asInt()).isEqualTo(1);

            // Instituciones: una VERIFIED con 2 listas publicadas y 1 borrador, otra PENDING solo con borrador.
            assertThat(admin.queryForList("SELECT slug || ':' || kind || ':' || status FROM tenant WHERE slug IN "
                    + "('escuela-ejemplo-norte','jardin-ejemplo-sur') ORDER BY slug", String.class))
                    .containsExactly("escuela-ejemplo-norte:INSTITUTION:VERIFIED", "jardin-ejemplo-sur:INSTITUTION:PENDING");
            assertThat(admin.queryForObject("""
                    SELECT count(*) FROM (
                      SELECT data_origin FROM academic_year UNION ALL SELECT data_origin FROM grade
                      UNION ALL SELECT data_origin FROM school_list UNION ALL SELECT data_origin FROM school_list_version
                      UNION ALL SELECT data_origin FROM school_list_item
                    ) x WHERE data_origin <> 'synthetic'""", Integer.class)).isZero();
            ApiClient school = new ApiClient(port);
            assertThat(school.login("admin.escuela.norte@example.test", SEED_PASSWORD).json().get("role").asString())
                    .isEqualTo("INSTITUTION_ADMIN");
            assertThat(school.get("/api/v1/institutions/me/lists").json().get("totalElements").asInt()).isEqualTo(3);
            assertThat(staff.get("/api/v1/bookstore/school-lists?institution=escuela-ejemplo-norte").json()
                    .get("totalElements").asInt()).isEqualTo(2);
            assertThat(staff.get("/api/v1/bookstore/school-lists?institution=jardin-ejemplo-sur").json()
                    .get("totalElements").asInt()).isZero();
        }

        // 5) Segunda ejecucion: idempotente (no duplica ni falla) y rellena sucursales de librerias sembradas antes de V6.
        assertThat(admin.queryForObject("SELECT count(*) FROM store s JOIN tenant t ON t.id = s.tenant_id "
                + "WHERE t.slug LIKE 'libreria-ejemplo-%' AND s.data_origin = 'synthetic'", Integer.class)).isEqualTo(3);
        admin.update("DELETE FROM store WHERE tenant_id = (SELECT id FROM tenant WHERE slug = 'libreria-ejemplo-norte')");
        long usersBefore = admin.queryForObject("SELECT count(*) FROM app_user", Long.class);
        try (ConfigurableApplicationContext context = start("local", "--kitlisto.seed.password=" + SEED_PASSWORD)) {
            assertThat(context.isRunning()).isTrue();
        }
        assertThat(seededTenants()).isEqualTo(2);
        assertThat(admin.queryForObject("SELECT count(*) FROM app_user", Long.class)).isEqualTo(usersBefore);
        assertThat(admin.queryForObject("SELECT count(*) FROM store s JOIN tenant t ON t.id = s.tenant_id "
                + "WHERE t.slug LIKE 'libreria-ejemplo-%'", Integer.class)).as("relleno sin duplicar").isEqualTo(3);
        assertThat(admin.queryForObject("""
                SELECT count(*) FROM product p JOIN tenant t ON t.id = p.tenant_id WHERE t.slug LIKE 'libreria-ejemplo-%'""",
                Integer.class)).isEqualTo(6);
        assertThat(admin.queryForObject("SELECT count(*) FROM school_list l JOIN tenant t ON t.id = l.tenant_id "
                + "WHERE t.slug IN ('escuela-ejemplo-norte','jardin-ejemplo-sur')", Integer.class)).isEqualTo(4);

        // La contrasena nunca aparece en los logs.
        assertThat(output.getAll()).doesNotContain(SEED_PASSWORD);
        List<String> seedLines = output.getAll().lines().filter(l -> l.contains("sintetic")).toList();
        assertThat(seedLines).isNotEmpty();
    }
}
