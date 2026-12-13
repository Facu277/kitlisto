package com.kitlisto;

import com.kitlisto.providers.FakeProvider;
import com.kitlisto.testsupport.PostgresTestSupport;
import com.kitlisto.providers.safety.ProviderSafetyCheck;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.contributor.Status;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Arranca la aplicación completa (perfiles local, test y demo) contra PostgreSQL real en Testcontainers
 * y comprueba que solo hay proveedores fake, que Flyway aplicó las migraciones (como migrator) y que el health responde UP.
 */
class FakeProvidersContextIT {


    private static final List<String> FORBIDDEN_BEAN_PACKAGES = List.of(
            "com.stripe.", "com.mercadopago.", "software.amazon.", "com.amazonaws.", "com.twilio.",
            "com.sendgrid.", "jakarta.mail.", "org.springframework.mail.", "org.springframework.web.client.",
            "org.springframework.web.reactive.function.client.");

    private ConfigurableApplicationContext run(String profile) {
        return new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.SERVLET)
                .profiles(profile)
                .run(PostgresTestSupport.argumentArray());
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test", "demo"})
    void fullApplicationStartsWithOnlyFakeProvidersFlywayAndHealthUp(String profile) throws Exception {
        try (ConfigurableApplicationContext context = run(profile)) {
            assertThat(context.getEnvironment().getActiveProfiles()).containsExactly(profile);
            // Solo el perfil local escucha unicamente en loopback.
            assertThat(context.getEnvironment().getProperty("server.address"))
                    .isEqualTo(profile.equals("local") ? "127.0.0.1" : null);

            // 1) Todos los beans de los 5 puertos son fake.
            for (Class<?> port : ProviderSafetyCheck.PROVIDER_PORTS) {
                Map<String, ?> beans = context.getBeansOfType(port);
                assertThat(beans).as("beans de %s", port.getSimpleName()).hasSize(1);
                assertThat(beans.values()).allSatisfy(bean -> assertThat(bean).isInstanceOf(FakeProvider.class));
            }

            // 2) Flyway (como kitlisto_migrator) aplico V1..V4; la app corre como kitlisto_app, sin superusuario ni BYPASSRLS.
            JdbcTemplate admin = PostgresTestSupport.adminJdbc();
            assertThat(admin.queryForList(
                    "select version from flyway_schema_history where success order by installed_rank", String.class))
                    .startsWith("1", "2", "3", "4");
            assertThat(admin.queryForObject(
                    "select installed_by from flyway_schema_history where version = '1'", String.class))
                    .isEqualTo(PostgresTestSupport.MIGRATOR_USER);
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            assertThat(jdbc.queryForObject("select current_user", String.class)).isEqualTo(PostgresTestSupport.APP_USER);
            assertThat(jdbc.queryForObject(
                    "select rolsuper or rolbypassrls from pg_roles where rolname = current_user", Boolean.class)).isFalse();
            assertThat(jdbc.queryForObject("select to_regclass('public.audit_log') is not null", Boolean.class))
                    .as("audit_log existe desde V3").isTrue();

            // 3) Health UP (bean y endpoint HTTP, sin detalles).
            assertThat(context.getBean(HealthEndpoint.class).health().getStatus()).isEqualTo(Status.UP);
            int port = ((WebServerApplicationContext) context).getWebServer().getPort();
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/actuator/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("\"status\":\"UP\"").doesNotContain("components").doesNotContain("details");

            // 4) Ningún bean pertenece a SDKs o clientes de servicios externos.
            for (String name : context.getBeanDefinitionNames()) {
                Class<?> type = context.getType(name);
                if (type != null) {
                    assertThat(FORBIDDEN_BEAN_PACKAGES)
                            .as("bean '%s' (%s)", name, type.getName())
                            .noneMatch(prefix -> type.getName().startsWith(prefix));
                }
            }
        }
    }
}
