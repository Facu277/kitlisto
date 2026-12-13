package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** 30 minutos de inactividad (Spring Session) y 12 horas absolutas (filtro con atributo createdAt). */
class SessionLifetimeIT extends AbstractApiIT {

    @Test
    void sessionIsConfiguredWith30MinutesOfInactivity() {
        TestData.Bookstore store = data.createBookstore();
        loggedIn(store.owner().email());

        Integer maxInactive = admin.queryForObject(
                "SELECT max_inactive_interval FROM spring_session WHERE principal_name = ?", Integer.class,
                store.owner().id().toString());
        assertThat(maxInactive).isEqualTo(30 * 60);
    }

    @Test
    void inactiveSessionExpiresAfter30Minutes() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);

        long thirtyOneMinutes = Duration.ofMinutes(31).toMillis();
        admin.update("UPDATE spring_session SET last_access_time = last_access_time - ?, expiry_time = expiry_time - ? "
                + "WHERE principal_name = ?", thirtyOneMinutes, thirtyOneMinutes, store.owner().id().toString());

        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(401);
    }

    @Test
    void activeUseKeepsTheSessionAliveWithinTheAbsoluteLimit() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());

        clock.advance(Duration.ofHours(11));

        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    void sessionDiesAfter12HoursEvenIfActive() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());

        clock.advance(Duration.ofHours(12).plusMinutes(1));

        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(api.get("/api/v1/bookstore/catalog/products").status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class,
                store.owner().id().toString())).as("la fila se borra").isZero();
        assertThat(api.login(store.owner().email(), TestData.PASSWORD).status()).as("puede volver a entrar").isEqualTo(200);
    }

    @Test
    void sessionsAreNotLimitedPerUser() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient first = loggedIn(store.owner().email());
        ApiClient second = loggedIn(store.owner().email());
        ApiClient third = loggedIn(store.owner().email());

        assertThat(first.get("/api/v1/auth/me").status()).isEqualTo(200);
        assertThat(second.get("/api/v1/auth/me").status()).isEqualTo(200);
        assertThat(third.get("/api/v1/auth/me").status()).isEqualTo(200);
    }
}
