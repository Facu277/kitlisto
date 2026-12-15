package com.kitlisto.deploy;

import com.kitlisto.testsupport.PostgresTestSupport;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * infra/neon/roles.sql tal como corre en Neon: un PostgreSQL limpio donde el dueño de la base NO es superusuario
 * (solo CREATEROLE/CREATEDB, como neondb_owner). Después del script, Flyway aplica todas las migraciones como
 * kitlisto_migrator y la aplicación entra como kitlisto_app sin DDL ni acceso fuera de RLS.
 */
class NeonRolesScriptIT {

    private static final String OWNER = "neondb_owner";
    private static final String OWNER_PASSWORD = "dueno-neon-sintetico-123";
    private static final String MIGRATOR_PASSWORD = "migrator-neon-sintetico-123";
    private static final String APP_PASSWORD = "app-neon-sintetico-123";
    private static final String DATABASE = "kitlisto";

    private static PostgreSQLContainer postgres;

    @BeforeAll
    static void startCleanCluster() {
        postgres = new PostgreSQLContainer(
                DockerImageName.parse(PostgresTestSupport.IMAGE).asCompatibleSubstituteFor("postgres"));
        postgres.start();
        superuser().execute("CREATE ROLE " + OWNER + " LOGIN CREATEROLE CREATEDB PASSWORD '" + OWNER_PASSWORD + "'");
        jdbc(postgres.getDatabaseName(), OWNER, OWNER_PASSWORD).execute("CREATE DATABASE " + DATABASE);
    }

    @AfterAll
    static void stop() {
        postgres.stop();
    }

    private static JdbcTemplate superuser() {
        return jdbc(postgres.getDatabaseName(), postgres.getUsername(), postgres.getPassword());
    }

    private static JdbcTemplate jdbc(String database, String user, String password) {
        return new JdbcTemplate(new SingleConnectionDataSource(url(database), user, password, true));
    }

    private static String url(String database) {
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
    }

    /** Sentencias del script con las variables de psql (:'x' y :"x") resueltas, como hace psql -v. */
    private static List<String> scriptStatements() throws IOException {
        String sql = Files.readString(Path.of("../infra/neon/roles.sql"), StandardCharsets.UTF_8)
                .replace(":'mig_pw'", "'" + MIGRATOR_PASSWORD + "'")
                .replace(":'app_pw'", "'" + APP_PASSWORD + "'")
                .replace(":\"dbname\"", "\"" + DATABASE + "\"");
        String withoutComments = sql.lines().filter(l -> !l.stripLeading().startsWith("--"))
                .reduce("", (a, b) -> a + b + "\n");
        return Arrays.stream(withoutComments.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    @Test
    void theNeonOwnerSetsUpTheRolesAndTheMigrationsAndTheAppWorkWithLeastPrivilege() throws IOException {
        JdbcTemplate owner = jdbc(DATABASE, OWNER, OWNER_PASSWORD);
        scriptStatements().forEach(owner::execute);

        assertThat(superuser().queryForObject(
                "SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = ?", String.class, DATABASE))
                .isEqualTo("kitlisto_migrator");
        assertThat(superuser().queryForObject(
                "SELECT count(*) FROM pg_auth_members m JOIN pg_roles r ON r.oid = m.roleid "
                        + "JOIN pg_roles u ON u.oid = m.member WHERE r.rolname = 'kitlisto_migrator' AND u.rolname = ? "
                        + "AND (m.set_option OR m.inherit_option)",
                Integer.class, OWNER))
                .as("al final el dueño de Neon no puede actuar como el migrator (queda solo la administración "
                        + "automática de PostgreSQL 16+ sobre los roles que crea)")
                .isZero();
        assertThat(superuser().queryForList(
                "SELECT rolname FROM pg_roles WHERE rolname LIKE 'kitlisto_%' AND (rolsuper OR rolbypassrls OR rolcreaterole)",
                String.class)).isEmpty();

        var result = Flyway.configure().dataSource(url(DATABASE), "kitlisto_migrator", MIGRATOR_PASSWORD)
                .locations("classpath:db/migration").load().migrate();
        assertThat(result.success).isTrue();
        assertThat(result.migrationsExecuted).isGreaterThan(15);

        JdbcTemplate app = jdbc(DATABASE, "kitlisto_app", APP_PASSWORD);
        assertThat(app.queryForObject("SELECT count(*) FROM tenant", Integer.class))
                .as("sin contexto de tenant, RLS no deja ver filas").isZero();
        assertThatThrownBy(() -> app.execute("CREATE TABLE intruso (id int)"))
                .as("la aplicación no tiene DDL").isInstanceOf(DataAccessException.class);
    }
}
