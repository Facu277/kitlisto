package com.kitlisto.deploy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Configuración de despliegue (Neon + Render): SSL de la base y puerto asignado por la plataforma, resueltos desde los
 * YAML reales. Sin variables, el comportamiento local no cambia.
 */
class DeployConfigTest {

    private static StandardEnvironment environment(Map<String, Object> variables, String... files) throws IOException {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        env.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        env.getPropertySources().addFirst(new MapPropertySource("variables", variables));
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        for (String file : files) {
            List<PropertySource<?>> sources = loader.load(file, new ClassPathResource(file));
            // Los perfiles pisan a la configuración base: se agregan antes en el orden de búsqueda.
            sources.forEach(source -> env.getPropertySources().addAfter("variables", source));
        }
        return env;
    }

    @Test
    void localKeepsTheDriverDefaultSslModeAndTheDevelopmentDatabase() throws IOException {
        StandardEnvironment env = environment(Map.of(), "application.yml");
        assertThat(env.getProperty("spring.datasource.url")).isEqualTo(
                "jdbc:postgresql://localhost:5434/kitlisto?logServerErrorDetail=false&sslmode=prefer");
    }

    @Test
    void aManagedDatabaseRequiresTlsAndKeepsHidingServerDetails() throws IOException {
        StandardEnvironment env = environment(Map.of(
                "KITLISTO_DB_HOST", "ep-ejemplo-123456.sa-east-1.aws.neon.tech",
                "KITLISTO_DB_PORT", "5432",
                "KITLISTO_DB_NAME", "kitlisto",
                "KITLISTO_DB_SSLMODE", "require"), "application.yml");
        assertThat(env.getProperty("spring.datasource.url")).isEqualTo(
                "jdbc:postgresql://ep-ejemplo-123456.sa-east-1.aws.neon.tech:5432/kitlisto"
                        + "?logServerErrorDetail=false&sslmode=require");
    }

    @Test
    void demoListensOnThePortAssignedByThePlatform() throws IOException {
        assertThat(environment(Map.of("PORT", "10000"), "application.yml", "application-demo.yml")
                .getProperty("server.port")).isEqualTo("10000");
        assertThat(environment(Map.of(), "application.yml", "application-demo.yml")
                .getProperty("server.port")).isEqualTo("8080");
        assertThat(environment(Map.of(), "application.yml", "application-demo.yml").getProperty("server.address"))
                .as("demo escucha en todas las interfaces del contenedor; local sigue solo en loopback")
                .isNull();
    }

    @Test
    void theManagedDatabaseHostIsEmptyUnlessDeclaredExplicitly() throws IOException {
        assertThat(environment(Map.of(), "application.yml").getProperty("kitlisto.database.managed-host")).isEmpty();
        assertThat(environment(Map.of("KITLISTO_ALLOWED_DB_HOST", "ep-ejemplo-123456.sa-east-1.aws.neon.tech"),
                "application.yml").getProperty("kitlisto.database.managed-host"))
                .isEqualTo("ep-ejemplo-123456.sa-east-1.aws.neon.tech");
    }
}
