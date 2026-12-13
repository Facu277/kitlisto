package com.kitlisto.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.time.Instant;

/**
 * Base de las pruebas de API: servidor real, reloj controlable y fixtures sinteticos. Todas las subclases comparten
 * el mismo contexto de Spring. Como el rate limit (en memoria) tambien se comparte, cada prueba adelanta el reloj
 * 20 minutos para empezar con ventanas limpias.
 */
@KitListoIT
@Import(AbstractApiIT.ClockConfig.class)
public abstract class AbstractApiIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock(Instant.now());
        }
    }

    private static volatile String cachedHash;

    @LocalServerPort
    protected int port;
    @Autowired
    protected PasswordEncoder passwordEncoder;
    @Autowired
    protected MutableClock clock;

    protected final JdbcTemplate admin = PostgresTestSupport.adminJdbc();
    protected TestData data;

    @BeforeEach
    void freshWindows() {
        clock.advance(Duration.ofMinutes(20));
        if (cachedHash == null) {
            cachedHash = passwordEncoder.encode(TestData.PASSWORD);
        }
        data = new TestData(admin, cachedHash);
    }

    protected ApiClient client() {
        return new ApiClient(port);
    }

    protected static String loginBody(String email, String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    /** Cliente ya autenticado como el usuario indicado. */
    protected ApiClient loggedIn(String email) {
        ApiClient api = client();
        ApiClient.Response response = api.login(email, TestData.PASSWORD);
        if (response.status() != 200) {
            throw new IllegalStateException("login de prueba fallo con " + response.status());
        }
        return api;
    }
}
