package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La sesion se revalida en CADA solicitud contra la base: quitar la membresia, cambiar el rol, deshabilitar al usuario o
 * suspender la libreria la invalida de inmediato (sin esperar a que expire), y no se puede "revivir" despues.
 */
class SessionRevocationIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    private int sessionRows(TestData.User user) {
        return admin.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class,
                user.id().toString());
    }

    private static String product() {
        return "{\"sku\":\"REV-" + UUID.randomUUID().toString().substring(0, 8) + "\",\"name\":\"X\",\"price\":1}";
    }

    @Test
    void removedMembershipRevokesEverySessionOfThatUserAndDeletesTheRows() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient first = loggedIn(store.staff().email());
        ApiClient second = loggedIn(store.staff().email());
        assertThat(sessionRows(store.staff())).isEqualTo(2);

        admin.update("DELETE FROM tenant_membership WHERE user_id = ?", store.staff().id());

        assertThat(first.get(BASE).status()).isEqualTo(401);
        assertThat(second.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(sessionRows(store.staff())).as("filas de sesion invalidadas").isZero();
        assertThat(client().login(store.staff().email(), TestData.PASSWORD).status())
                .as("sin membresia no puede volver a entrar").isEqualTo(401);
    }

    @Test
    void membershipMovedToAnotherTenantInvalidatesTheOldSession() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        ApiClient staffA = loggedIn(a.staff().email());
        UUID productOfA = data.createProduct(a.tenantId(), "REV-" + UUID.randomUUID().toString().substring(0, 8), "De A");
        assertThat(staffA.get(BASE + "/" + productOfA).status()).isEqualTo(200);

        admin.update("DELETE FROM tenant_membership WHERE user_id = ?", a.staff().id());
        data.addMembership(b.tenantId(), a.staff().id(), "BOOKSTORE_STAFF");

        assertThat(staffA.get(BASE + "/" + productOfA).status()).as("la sesion vieja apuntaba a la membresia anterior")
                .isEqualTo(401);
        ApiClient fresh = loggedIn(a.staff().email());
        assertThat(fresh.get("/api/v1/auth/me").json().get("tenant").get("slug").asString()).isEqualTo(b.slug());
        assertThat(fresh.get(BASE + "/" + productOfA).status()).as("ya no ve lo de A").isEqualTo(404);
    }

    @Test
    void demotedOwnerCannotWriteWithTheOldSessionAndNothingIsWritten() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        assertThat(owner.postJson(BASE, product()).status()).isEqualTo(201);

        admin.update("UPDATE tenant_membership SET role = 'BOOKSTORE_STAFF' WHERE user_id = ?", store.owner().id());

        assertThat(owner.postJson(BASE, product()).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
        // Con una sesion nueva queda como STAFF: lee pero no escribe.
        ApiClient relogged = loggedIn(store.owner().email());
        assertThat(relogged.get(BASE).status()).isEqualTo(200);
        assertThat(relogged.postJson(BASE, product()).status()).isEqualTo(403);
    }

    @Test
    void promotedStaffKeepsTheOldRoleUntilANewLogin() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient staff = loggedIn(store.staff().email());
        // Un solo propietario por libreria: se degrada al propietario y se asciende al staff.
        admin.update("UPDATE tenant_membership SET role = 'BOOKSTORE_STAFF' WHERE user_id = ?", store.owner().id());
        admin.update("UPDATE tenant_membership SET role = 'BOOKSTORE_OWNER' WHERE user_id = ?", store.staff().id());

        assertThat(staff.get(BASE).status()).as("la sesion con rol viejo se invalida").isEqualTo(401);
        ApiClient relogged = loggedIn(store.staff().email());
        assertThat(relogged.postJson(BASE, product()).status()).isEqualTo(201);
    }

    @Test
    void suspendedTenantRevokesSessionsOnReadsAndWritesAndBlocksLogin() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient staff = loggedIn(store.staff().email());

        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", store.tenantId());

        assertThat(owner.postJson(BASE, product()).status()).isEqualTo(401);
        assertThat(staff.get(BASE).status()).isEqualTo(401);
        assertThat(owner.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(sessionRows(store.owner())).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isZero();
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(401);

        // Al reactivar la libreria hay que iniciar sesion de nuevo: la sesion revocada no revive.
        admin.update("UPDATE tenant SET status = 'VERIFIED' WHERE id = ?", store.tenantId());
        assertThat(owner.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void disabledUserIsRevokedAndReenablingDoesNotReviveTheSession() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        admin.update("UPDATE app_user SET status = 'DISABLED' WHERE id = ?", store.owner().id());
        assertThat(owner.get(BASE).status()).isEqualTo(401);
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE actor_user_id = ? AND action = 'AUTH_LOGIN_SUCCEEDED' "
                + "AND created_at > now() - interval '1 minute'", Integer.class, store.owner().id()))
                .as("solo el login previo a la baja").isEqualTo(1);

        admin.update("UPDATE app_user SET status = 'ACTIVE' WHERE id = ?", store.owner().id());
        assertThat(owner.get(BASE).status()).as("la sesion invalidada no revive").isEqualTo(401);
    }

    @Test
    void sessionIdleWindowSlidesWithActivityAndExpiredSessionsCannotBeRevived() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());
        long twentyMinutes = Duration.ofMinutes(20).toMillis();
        String sql = "UPDATE spring_session SET last_access_time = last_access_time - ?, expiry_time = expiry_time - ? "
                + "WHERE principal_name = ?";
        String principal = store.owner().id().toString();

        // 20 min de silencio, una peticion (renueva), otros 20 min: 40 min desde el login pero nunca >30 sin actividad.
        admin.update(sql, twentyMinutes, twentyMinutes, principal);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
        admin.update(sql, twentyMinutes, twentyMinutes, principal);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);

        // 31 min de silencio: expira, y seguir enviando la cookie no la revive.
        long thirtyOne = Duration.ofMinutes(31).toMillis();
        admin.update(sql, thirtyOne, thirtyOne, principal);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(api.get(BASE).status()).isEqualTo(401);
    }

    @Test
    void sessionJustInsideTheIdleWindowStillWorks() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());
        long twentyNine = Duration.ofMinutes(29).toMillis();

        admin.update("UPDATE spring_session SET last_access_time = last_access_time - ?, expiry_time = expiry_time - ? "
                + "WHERE principal_name = ?", twentyNine, twentyNine, store.owner().id().toString());

        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    void absoluteLifetimeAppliesToWritesTooAndLeavesNoDataBehind() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());
        assertThat(api.postJson(BASE, product()).status()).isEqualTo(201);

        clock.advance(Duration.ofHours(12).plusMinutes(1));

        assertThat(api.postJson(BASE, product()).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
    }

    @Test
    void logoutOfOneSessionDoesNotAffectAnotherSessionAndTheLoggedOutCookieAndCsrfAreDead() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient first = loggedIn(store.owner().email());
        ApiClient second = loggedIn(store.owner().email());
        String deadCookie = first.cookie("KL_SESSION");
        String deadCsrf = first.cookie("XSRF-TOKEN");

        assertThat(first.postJson("/api/v1/auth/logout", null).status()).isEqualTo(204);

        assertThat(second.get("/api/v1/auth/me").status()).isEqualTo(200);
        ApiClient replay = client();
        replay.setCookie("KL_SESSION", deadCookie);
        replay.setCookie("XSRF-TOKEN", deadCsrf);
        assertThat(replay.postJson(BASE, product(), "X-XSRF-TOKEN", deadCsrf).status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isZero();
    }
}
