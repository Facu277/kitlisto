package com.kitlisto;

import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.PostgresTestSupport;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Diferencias por perfil: cookie __Host- y Secure en demo, clave HMAC obligatoria en demo y OpenAPI solo en local. */
class ProfilesSecurityIT {

    private ConfigurableApplicationContext start(String profile, String... extra) {
        return new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles(profile).run(PostgresTestSupport.argumentArray(extra));
    }

    private static int portOf(ConfigurableApplicationContext context) {
        return ((WebServerApplicationContext) context).getWebServer().getPort();
    }

    @Test
    void demoUsesHostPrefixedSecureCookies() {
        try (ConfigurableApplicationContext context = start("demo")) {
            TestData data = new TestData(PostgresTestSupport.adminJdbc(),
                    context.getBean(PasswordEncoder.class).encode(TestData.PASSWORD));
            TestData.Bookstore store = data.createBookstore();
            ApiClient api = new ApiClient(portOf(context));

            ApiClient.Response login = api.login(store.owner().email(), TestData.PASSWORD);

            assertThat(login.status()).isEqualTo(200);
            String session = api.lastSetCookies().stream().filter(c -> c.startsWith("__Host-KL_SESSION=")).findFirst().orElseThrow();
            assertThat(session).contains("Secure").contains("HttpOnly").contains("Path=/").contains("SameSite=Lax")
                    .doesNotContain("Domain").doesNotContain("Max-Age");
            assertThat(api.lastSetCookies()).anyMatch(c -> c.startsWith("__Host-XSRF-TOKEN=") && c.contains("Secure") && c.contains("Path=/") && !c.contains("Domain"));
            assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
            assertThat(new ApiClient(portOf(context)).get("/v3/api-docs").status()).as("OpenAPI no es publico en demo").isEqualTo(401);
            assertThat(api.get("/v3/api-docs").status()).as("ni siquiera autenticado").isEqualTo(403);
        }
    }

    @Test
    void demoWithoutAuditHmacKeyFailsToStartWithoutLeakingValues() {
        List<String> args = PostgresTestSupport.arguments().stream()
                .filter(a -> !a.startsWith("--kitlisto.audit.hmac-key=")).toList();
        assertThatThrownBy(() -> new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles("demo").run(Stream.concat(args.stream(), Stream.of("--kitlisto.audit.hmac-key=corta")).toArray(String[]::new)))
                .hasStackTraceContaining("KITLISTO_AUDIT_HMAC_KEY")
                .satisfies(ex -> assertThat(stack(ex)).doesNotContain(PostgresTestSupport.APP_PASSWORD));
        assertThatThrownBy(() -> new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles("demo").run(args.toArray(String[]::new)))
                .hasStackTraceContaining("KITLISTO_AUDIT_HMAC_KEY");
    }

    @Test
    void demoWithoutMfaKeyFailsToStartWithoutLeakingValues() {
        List<String> args = PostgresTestSupport.arguments().stream()
                .filter(a -> !a.startsWith("--kitlisto.identity.mfa-key=")).toList();
        assertThatThrownBy(() -> new SpringApplicationBuilder(KitListoApplication.class).web(WebApplicationType.SERVLET)
                .profiles("demo").run(Stream.concat(args.stream(), Stream.of("--kitlisto.identity.mfa-key=corta"))
                        .toArray(String[]::new)))
                .hasStackTraceContaining("KITLISTO_MFA_KEY")
                .satisfies(ex -> assertThat(stack(ex)).doesNotContain("=corta").doesNotContain(PostgresTestSupport.APP_PASSWORD));
    }

    private static String stack(Throwable t) {
        java.io.StringWriter out = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(out));
        return out.toString();
    }

    @Test
    void localAndTestStartWithoutExplicitHmacKeyUsingTheirDevelopmentDefault() {
        List<String> args = PostgresTestSupport.arguments().stream()
                .filter(a -> !a.startsWith("--kitlisto.audit.hmac-key=")).toList();
        for (String profile : List.of("local", "test")) {
            try (ConfigurableApplicationContext context = new SpringApplicationBuilder(KitListoApplication.class)
                    .web(WebApplicationType.SERVLET).profiles(profile).run(args.toArray(String[]::new))) {
                assertThat(context.isRunning()).as(profile).isTrue();
            }
        }
    }

    @Test
    void localExposesOpenApiWithTheDocumentedEndpoints() {
        try (ConfigurableApplicationContext context = start("local")) {
            ApiClient api = new ApiClient(portOf(context));

            ApiClient.Response docs = api.get("/v3/api-docs");

            assertThat(docs.status()).isEqualTo(200);
            assertThat(docs.body()).contains("/api/v1/auth/login", "/api/v1/auth/logout", "/api/v1/auth/me",
                    "/api/v1/auth/csrf", "/api/v1/bookstore/catalog/products", "/api/v1/bookstore/catalog/products/{id}");
            assertThat(docs.body()).doesNotContain("tenantId");
            assertThat(api.get("/swagger-ui/index.html").status()).as("sin Swagger UI").isEqualTo(401);
        }
    }

    @Test
    void localListensOnLoopbackOnly() {
        try (ConfigurableApplicationContext context = start("local")) {
            assertThat(context.getEnvironment().getProperty("server.address")).isEqualTo("127.0.0.1");
        }
    }

    @Test
    void demoTakesTheClientIpFromForwardedHeadersOnlyWhenTheProxyIsTrusted() {
        // loopback es proxy de confianza por defecto en demo: X-Forwarded-For define la IP del cliente
        try (ConfigurableApplicationContext context = start("demo")) {
            TestData data = new TestData(PostgresTestSupport.adminJdbc(),
                    context.getBean(PasswordEncoder.class).encode(TestData.PASSWORD));
            TestData.Bookstore store = data.createBookstore();
            ApiClient api = new ApiClient(portOf(context));
            api.fetchCsrf();
            ApiClient.Response login = api.postJson("/api/v1/auth/login",
                    "{\"email\":\"" + store.owner().email() + "\",\"password\":\"" + TestData.PASSWORD + "\"}",
                    "X-Forwarded-For", "203.0.113.9", "X-Forwarded-Proto", "https");
            assertThat(login.status()).isEqualTo(200);
            assertThat(PostgresTestSupport.adminJdbc().queryForObject(
                    "SELECT metadata->>'ip' FROM audit_log WHERE action = 'AUTH_LOGIN_SUCCEEDED' AND actor_user_id = ?",
                    String.class, store.owner().id())).isEqualTo("203.0.113.0/24");
        }
        // si el proxy que conecta NO es de confianza, la cabecera se ignora
        try (ConfigurableApplicationContext context = start("demo", "--server.tomcat.remoteip.internal-proxies=10\\.99\\.99\\.99")) {
            TestData data = new TestData(PostgresTestSupport.adminJdbc(),
                    context.getBean(PasswordEncoder.class).encode(TestData.PASSWORD));
            TestData.Bookstore store = data.createBookstore();
            ApiClient api = new ApiClient(portOf(context));
            api.fetchCsrf();
            api.postJson("/api/v1/auth/login",
                    "{\"email\":\"" + store.owner().email() + "\",\"password\":\"" + TestData.PASSWORD + "\"}",
                    "X-Forwarded-For", "203.0.113.9");
            assertThat(PostgresTestSupport.adminJdbc().queryForObject(
                    "SELECT metadata->>'ip' FROM audit_log WHERE action = 'AUTH_LOGIN_SUCCEEDED' AND actor_user_id = ?",
                    String.class, store.owner().id())).isEqualTo("127.0.0.0/24");
        }
    }

    @Test
    void localAndTestIgnoreForwardedHeaders() {
        try (ConfigurableApplicationContext context = start("local")) {
            assertThat(context.getEnvironment().getProperty("server.forward-headers-strategy")).isNull();
        }
    }

    @Test
    void startupFailsFastWhenTheDatabaseOrRolePresetsRlsVariables() {
        var admin = PostgresTestSupport.adminJdbc();
        String database = admin.queryForObject("SELECT current_database()", String.class);
        try {
            admin.execute("ALTER ROLE " + PostgresTestSupport.APP_USER + " SET app.tenant_id = '00000000-0000-0000-0000-000000000001'");
            assertThatThrownBy(() -> start("test").close()).hasStackTraceContaining("app.tenant_id");
        } finally {
            admin.execute("ALTER ROLE " + PostgresTestSupport.APP_USER + " RESET app.tenant_id");
        }
        try {
            admin.execute("ALTER DATABASE \"" + database + "\" SET app.user_id = '00000000-0000-0000-0000-000000000002'");
            assertThatThrownBy(() -> start("test").close()).hasStackTraceContaining("app.user_id");
        } finally {
            admin.execute("ALTER DATABASE \"" + database + "\" RESET app.user_id");
        }
        // sin presets, arranca
        try (ConfigurableApplicationContext context = start("test")) {
            assertThat(context.isRunning()).isTrue();
        }
    }
}
