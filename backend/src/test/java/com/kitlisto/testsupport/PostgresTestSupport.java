package com.kitlisto.testsupport;

import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * PostgreSQL 18 compartido por todas las pruebas de integracion de la JVM (se arranca una sola vez).
 *
 * <p>Misma imagen (digest) que infra/docker-compose.yml y mismos roles: se monta infra/db/init/01-roles.sh, que crea
 * {@code kitlisto_migrator} (Flyway) y {@code kitlisto_app} (aplicacion, sujeta a RLS). El superusuario del contenedor
 * solo se usa para preparar/limpiar fixtures desde la prueba ({@link #adminJdbc()}), nunca desde la aplicacion.
 */
public final class PostgresTestSupport {

    /** Mismo digest que infra/docker-compose.yml. */
    public static final String IMAGE =
            "postgres:18-alpine@sha256:160c9d77c84f677c94b26bd4756374f9e5a482a2d225b727776e4d8ad864bf58";

    public static final String APP_USER = "kitlisto_app";
    public static final String APP_PASSWORD = "kitlisto_app_local_only";
    public static final String MIGRATOR_USER = "kitlisto_migrator";
    public static final String MIGRATOR_PASSWORD = "kitlisto_migrator_local_only";
    /** Clave HMAC de pruebas (>= 32 caracteres) para perfiles que no traen una por defecto (demo). */
    public static final String AUDIT_HMAC_KEY = "integration-test-audit-hmac-key-0123456789";
    public static final String MFA_KEY = "integration-test-mfa-key-0123456789abcdef";

    private static final PostgreSQLContainer POSTGRES;
    private static JdbcTemplate admin;
    private static JdbcTemplate app;

    static {
        Path script = Path.of("../infra/db/init/01-roles.sh").toAbsolutePath().normalize();
        POSTGRES = new PostgreSQLContainer(DockerImageName.parse(IMAGE).asCompatibleSubstituteFor("postgres"))
                .withCopyFileToContainer(MountableFile.forHostPath(script, 0755),
                        "/docker-entrypoint-initdb.d/01-roles.sh");
        POSTGRES.start();
    }

    private PostgresTestSupport() {
    }

    /** URL del contenedor con las mismas opciones que application.yml (sin DETAIL del servidor en los errores). */
    public static String jdbcUrl() {
        String url = POSTGRES.getJdbcUrl();
        return url + (url.contains("?") ? "&" : "?") + "logServerErrorDetail=false";
    }

    public static String host() {
        return POSTGRES.getHost();
    }

    /** Argumentos de linea de comandos: app como kitlisto_app, Flyway como kitlisto_migrator. */
    public static List<String> arguments() {
        List<String> args = new ArrayList<>();
        args.add("--server.port=0");
        args.add("--spring.datasource.url=" + jdbcUrl());
        args.add("--spring.datasource.username=" + APP_USER);
        args.add("--spring.datasource.password=" + APP_PASSWORD);
        args.add("--spring.flyway.user=" + MIGRATOR_USER);
        args.add("--spring.flyway.password=" + MIGRATOR_PASSWORD);
        args.add("--kitlisto.audit.hmac-key=" + AUDIT_HMAC_KEY);
        args.add("--kitlisto.identity.mfa-key=" + MFA_KEY);
        return args;
    }

    public static String[] argumentArray(String... extra) {
        List<String> args = arguments();
        args.addAll(List.of(extra));
        return args.toArray(String[]::new);
    }

    /** Conexion como superusuario del contenedor (ignora RLS): solo para fixtures y verificaciones de las pruebas. */
    public static synchronized JdbcTemplate adminJdbc() {
        if (adminTemplate == null) {
            adminTemplate = new JdbcTemplate(pool(POSTGRES.getUsername(), POSTGRES.getPassword()));
        }
        return adminTemplate;
    }

    /** Conexion como kitlisto_app SIN contexto RLS (para probar fail-closed). */
    public static synchronized JdbcTemplate appJdbc() {
        if (appTemplate == null) {
            appTemplate = new JdbcTemplate(pool(APP_USER, APP_PASSWORD));
        }
        return appTemplate;
    }

    private static DataSource pool(String user, String password) {
        com.zaxxer.hikari.HikariDataSource pool = (com.zaxxer.hikari.HikariDataSource) DataSourceBuilder.create()
                .type(com.zaxxer.hikari.HikariDataSource.class).url(jdbcUrl()).username(user).password(password).build();
        pool.setMaximumPoolSize(3);
        return pool;
    }

    private static JdbcTemplate adminTemplate;
    private static JdbcTemplate appTemplate;
}
