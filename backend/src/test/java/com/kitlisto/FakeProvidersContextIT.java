package com.kitlisto;

import com.kitlisto.providers.FakeProvider;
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
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Arranca la aplicación completa (perfiles local, test y demo) contra PostgreSQL real en Testcontainers
 * y comprueba que solo hay proveedores fake, que Flyway aplicó la V1 y que el health responde UP.
 */
@Testcontainers
class FakeProvidersContextIT {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");

    private static final List<String> FORBIDDEN_BEAN_PACKAGES = List.of(
            "com.stripe.", "com.mercadopago.", "software.amazon.", "com.amazonaws.", "com.twilio.",
            "com.sendgrid.", "jakarta.mail.", "org.springframework.mail.", "org.springframework.web.client.",
            "org.springframework.web.reactive.function.client.");

    private ConfigurableApplicationContext run(String profile) {
        return new SpringApplicationBuilder(KitListoApplication.class)
                .web(WebApplicationType.SERVLET)
                .profiles(profile)
                .run("--server.port=0",
                        "--spring.datasource.url=" + POSTGRES.getJdbcUrl(),
                        "--spring.datasource.username=" + POSTGRES.getUsername(),
                        "--spring.datasource.password=" + POSTGRES.getPassword());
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

            // 2) Flyway aplicó y registró la V1 (línea base sin tablas: audit_log llega en 1b con RLS).
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            Map<String, Object> v1 = jdbc.queryForMap(
                    "select version, description, success from flyway_schema_history where version = '1'");
            assertThat(v1).containsEntry("description", "baseline").containsEntry("success", true);
            assertThat(jdbc.queryForObject("select count(*) from flyway_schema_history where success", Integer.class))
                    .isEqualTo(1);
            assertThat(jdbc.queryForObject("select to_regclass('public.audit_log') is null", Boolean.class))
                    .as("audit_log ya no forma parte de V1").isTrue();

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
