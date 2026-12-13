package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Login, CSRF, sesion, logout, me, rate limit y auditoria de autenticacion contra la aplicacion completa. */
class AuthenticationIT extends AbstractApiIT {

    @Test
    void csrfEndpointIsPublicAndSetsReadableCookieAndSecurityHeaders() {
        ApiClient api = client();

        ApiClient.Response response = api.get("/api/v1/auth/csrf");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.json().get("headerName").asString()).isEqualTo("X-XSRF-TOKEN");
        assertThat(response.json().get("token").asString()).isNotBlank();
        String xsrfCookie = api.lastSetCookies().stream().filter(c -> c.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow();
        assertThat(xsrfCookie).doesNotContain("HttpOnly");
        assertThat(api.cookie("XSRF-TOKEN")).isEqualTo(response.json().get("token").asString());
        assertThat(response.header("Content-Security-Policy"))
                .contains("default-src 'none'; frame-ancestors 'none'; base-uri 'none'");
        assertThat(response.header("X-Content-Type-Options")).contains("nosniff");
        assertThat(response.header("X-Frame-Options")).contains("DENY");
        assertThat(response.header("Referrer-Policy")).contains("no-referrer");
        assertThat(response.header("Cross-Origin-Resource-Policy")).contains("same-origin");
        assertThat(response.header("Cache-Control")).hasValueSatisfying(v -> assertThat(v).contains("no-store"));
        assertThat(response.header("Strict-Transport-Security")).as("HSTS solo en HTTPS").isEmpty();
        assertThat(response.header("Access-Control-Allow-Origin")).isEmpty();
        assertThat(response.header("X-Request-Id")).isPresent();
    }

    @Test
    void corsPreflightIsNotAllowed() {
        ApiClient.Response response = client().send("OPTIONS", "/api/v1/auth/login", null, false,
                "Origin", "https://otro.example.test", "Access-Control-Request-Method", "POST");
        assertThat(response.header("Access-Control-Allow-Origin")).isEmpty();
        assertThat(response.status()).isGreaterThanOrEqualTo(400);
    }

    @Test
    void loginWithoutCsrfTokenIsForbiddenAsProblemDetails() {
        ApiClient.Response response = client().postJsonWithoutCsrf("/api/v1/auth/login",
                loginBody("x@example.test", "Contrasena-Sintetica-123"));

        assertThat(response.status()).isEqualTo(403);
        assertThat(response.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
    }

    @Test
    void successfulLoginReturnsMeCreatesHardenedSessionCookieAndRotatesCsrf() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        String csrfBefore = api.fetchCsrf();

        ApiClient.Response login = api.postJson("/api/v1/auth/login",
                loginBody(store.owner().email(), TestData.PASSWORD));

        assertThat(login.status()).isEqualTo(200);
        assertThat(login.json().get("role").asString()).isEqualTo("BOOKSTORE_OWNER");
        assertThat(login.json().get("tenant").get("slug").asString()).isEqualTo(store.slug());
        assertThat(login.body()).doesNotContain("password").doesNotContain("argon2");

        String sessionCookie = api.lastSetCookies().stream().filter(c -> c.startsWith("KL_SESSION=")).findFirst().orElseThrow();
        assertThat(sessionCookie).contains("HttpOnly").contains("Path=/").contains("SameSite=Lax")
                .doesNotContain("Domain").doesNotContain("Max-Age").doesNotContain("Expires").doesNotContain("Secure");
        assertThat(api.cookie("XSRF-TOKEN")).as("el token CSRF se rota al autenticar").isNotEqualTo(csrfBefore);

        ApiClient.Response me = api.get("/api/v1/auth/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.body()).isEqualTo(login.body());
    }

    @Test
    void oldCsrfTokenIsRejectedAfterLogin() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        String oldToken = api.fetchCsrf();
        api.postJson("/api/v1/auth/login", loginBody(store.owner().email(), TestData.PASSWORD));

        ApiClient.Response response = api.send("POST", "/api/v1/auth/logout", null, false, "X-XSRF-TOKEN", oldToken);

        assertThat(response.status()).isEqualTo(403);
    }

    @Test
    void sessionFixationIsPreventedBySessionIdChange() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        api.login(store.owner().email(), TestData.PASSWORD);
        String firstSession = api.cookie("KL_SESSION");
        ApiClient attacker = client();
        attacker.setCookie("KL_SESSION", firstSession);
        // Un segundo login desde el mismo cliente (con cookie previa) debe emitir un identificador distinto.
        api.postJson("/api/v1/auth/login", loginBody(store.staff().email(), TestData.PASSWORD));
        assertThat(api.cookie("KL_SESSION")).isNotEqualTo(firstSession);
        assertThat(attacker.get("/api/v1/auth/me").status()).as("la sesion anterior ya no sirve").isEqualTo(401);
    }

    @Test
    void sessionStoresOnlyIdsAndRole() {
        TestData.Bookstore store = data.createBookstore();
        loggedIn(store.owner().email());

        List<String> attributes = admin.queryForList("""
                SELECT encode(a.attribute_bytes, 'escape') FROM spring_session s
                JOIN spring_session_attributes a ON a.session_primary_id = s.primary_id
                WHERE s.principal_name = ?""", String.class, store.owner().id().toString());
        assertThat(attributes).isNotEmpty();
        String all = String.join("|", attributes);
        assertThat(all).doesNotContain(store.owner().email()).doesNotContain("argon2").doesNotContain("Usuario de prueba");
    }

    @Test
    void allFailureModesReturnTheSameProblem() {
        TestData.Bookstore store = data.createBookstore();
        TestData.User disabled = data.createUser("inactivo-" + UUID.randomUUID() + "@example.test", "DISABLED");
        data.addMembership(store.tenantId(), disabled.id(), "BOOKSTORE_STAFF");
        TestData.User orphan = data.createUser("sin-membresia-" + UUID.randomUUID() + "@example.test", "ACTIVE");

        List<ApiClient.Response> failures = List.of(
                attempt(store.owner().email(), "contrasena-incorrecta-1"),
                attempt("no-existe-" + UUID.randomUUID() + "@example.test", TestData.PASSWORD),
                attempt(disabled.email(), TestData.PASSWORD),
                attempt(orphan.email(), TestData.PASSWORD));

        for (ApiClient.Response failure : failures) {
            assertThat(failure.status()).isEqualTo(401);
            assertThat(failure.json().get("title").asString()).isEqualTo("Credenciales inválidas");
            assertThat(failure.json().get("detail").asString()).isEqualTo("Credenciales inválidas.");
            assertThat(failure.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
            assertThat(failure.all("Set-Cookie")).as("sin sesion tras un fallo").noneMatch(c -> c.startsWith("KL_SESSION"));
        }
    }

    private ApiClient.Response attempt(String email, String password) {
        ApiClient api = client();
        api.fetchCsrf();
        return api.postJson("/api/v1/auth/login", loginBody(email, password));
    }

    @Test
    void emailIsTrimmedAndCaseInsensitive() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        api.fetchCsrf();

        ApiClient.Response response = api.postJson("/api/v1/auth/login",
                loginBody("  " + store.owner().email().toUpperCase() + "  ", TestData.PASSWORD));

        assertThat(response.status()).isEqualTo(200);
    }

    @Test
    void loginRequiresJsonAndRejectsUnknownOrOversizedFields() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        api.fetchCsrf();

        assertThat(api.postRaw("/api/v1/auth/login", "text/plain", "email=a&password=b").status()).isEqualTo(415);
        assertThat(api.postRaw("/api/v1/auth/login", "application/x-www-form-urlencoded", "email=a&password=b").status())
                .isEqualTo(415);
        assertThat(api.postJson("/api/v1/auth/login", "{\"email\":\"" + store.owner().email()
                + "\",\"password\":\"x\",\"tenantId\":\"" + store.tenantId() + "\"}").status()).isEqualTo(400);
        assertThat(api.postJson("/api/v1/auth/login", loginBody("a@example.test", "p".repeat(129))).status()).isEqualTo(400);
        assertThat(api.postJson("/api/v1/auth/login", loginBody("a".repeat(250) + "@example.test", "x")).status()).isEqualTo(400);
        ApiClient.Response malformed = api.postJson("/api/v1/auth/login", "{no es json");
        assertThat(malformed.status()).isEqualTo(400);
        assertThat(malformed.body()).doesNotContain("no es json").doesNotContain("Exception");
    }

    @Test
    void validationErrorsNameTheFieldButNeverTheValue() {
        ApiClient api = client();
        api.fetchCsrf();

        ApiClient.Response response = api.postJson("/api/v1/auth/login", loginBody("", "secreto-que-no-debe-aparecer"));

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).contains("email").doesNotContain("secreto-que-no-debe-aparecer");
    }

    @Test
    void logoutInvalidatesSessionDeletesRowAndExpiresCookie() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());
        String sessionId = api.cookie("KL_SESSION");
        assertThat(sessionRows(store)).isEqualTo(1);

        ApiClient.Response logout = api.postJson("/api/v1/auth/logout", null);

        assertThat(logout.status()).isEqualTo(204);
        assertThat(api.lastSetCookies()).anyMatch(c -> c.startsWith("KL_SESSION=") && c.contains("Max-Age=0"));
        assertThat(sessionRows(store)).isZero();
        ApiClient replay = client();
        replay.setCookie("KL_SESSION", sessionId);
        assertThat(replay.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(401);
    }

    private int sessionRows(TestData.Bookstore store) {
        return admin.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class,
                store.owner().id().toString());
    }

    @Test
    void logoutWithoutCsrfIsForbiddenAndKeepsTheSession() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = loggedIn(store.owner().email());

        assertThat(api.postJsonWithoutCsrf("/api/v1/auth/logout", null).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    @Test
    void meWithoutSessionIsUnauthorizedProblemWithoutDetails() {
        ApiClient.Response response = client().get("/api/v1/auth/me");

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
        assertThat(response.body()).doesNotContain("Exception").doesNotContain("at com.");
        assertThat(response.all("Set-Cookie")).as("un 401 no crea sesion anonima").noneMatch(c -> c.startsWith("KL_SESSION"));
    }

    @Test
    void accountIsBlockedAfterFiveFailuresEvenWithTheRightPassword() {
        TestData.Bookstore store = data.createBookstore();
        for (int i = 0; i < 5; i++) {
            assertThat(attempt(store.owner().email(), "incorrecta-" + i).status()).isEqualTo(401);
        }

        ApiClient.Response blocked = attempt(store.owner().email(), TestData.PASSWORD);

        assertThat(blocked.status()).isEqualTo(429);
        assertThat(blocked.header("Retry-After")).hasValueSatisfying(v -> assertThat(Long.parseLong(v)).isBetween(1L, 900L));
        assertThat(attempt(data.createBookstore().owner().email(), TestData.PASSWORD).status())
                .as("otra cuenta no se ve afectada").isEqualTo(200);

        clock.advance(java.time.Duration.ofMinutes(16));
        assertThat(attempt(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void unknownAccountsAreAlsoRateLimited() {
        String ghost = "fantasma-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            assertThat(attempt(ghost, "x-" + i).status()).isEqualTo(401);
        }
        assertThat(attempt(ghost, "x").status()).isEqualTo(429);
    }

    @Test
    void ipIsBlockedAfterTwentyFailuresAcrossAccounts() {
        for (int i = 0; i < 20; i++) {
            attempt("ip-" + i + "-" + UUID.randomUUID() + "@example.test", "incorrecta");
        }
        ApiClient.Response response = attempt("otro-" + UUID.randomUUID() + "@example.test", "incorrecta");
        assertThat(response.status()).isEqualTo(429);
        assertThat(response.header("Retry-After")).isPresent();
    }

    @Test
    void xForwardedForIsIgnoredForRateLimiting() {
        String ghost = "xff-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            ApiClient api = client();
            api.fetchCsrf();
            api.postJson("/api/v1/auth/login", loginBody(ghost, "x"), "X-Forwarded-For", "203.0.113." + i);
        }
        ApiClient api = client();
        api.fetchCsrf();
        assertThat(api.postJson("/api/v1/auth/login", loginBody(ghost, "x"), "X-Forwarded-For", "198.51.100.9").status())
                .isEqualTo(429);
    }

    @Test
    void loginAndLogoutAreAuditedWithoutPlainEmailOrPassword() {
        TestData.Bookstore store = data.createBookstore();
        String ghost = "auditoria-" + UUID.randomUUID() + "@example.test";
        attempt(ghost, "clave-que-no-debe-quedar");
        attempt(store.owner().email(), "clave-incorrecta-2");
        ApiClient api = loggedIn(store.owner().email());
        api.postJson("/api/v1/auth/logout", null);

        List<Map<String, Object>> success = admin.queryForList(
                "SELECT * FROM audit_log WHERE action = 'AUTH_LOGIN_SUCCEEDED' AND actor_user_id = ?", store.owner().id());
        assertThat(success).hasSize(1);
        assertThat(success.get(0).get("tenant_id")).isEqualTo(store.tenantId());
        assertThat(success.get(0).get("outcome")).isEqualTo("SUCCESS");
        assertThat(success.get(0).get("data_origin")).isEqualTo("synthetic");
        assertThat(success.get(0).get("request_id")).isNotNull();
        String metadata = success.get(0).get("metadata").toString();
        assertThat(metadata).contains("email_hmac").contains("127.0.0.0/24").doesNotContain(store.owner().email());

        List<Map<String, Object>> failed = admin.queryForList(
                "SELECT * FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' AND actor_user_id = ?", store.owner().id());
        assertThat(failed).hasSize(1);
        assertThat(failed.get(0).get("tenant_id")).isNull();
        assertThat(failed.get(0).get("outcome")).isEqualTo("FAILURE");

        List<Map<String, Object>> unknown = admin.queryForList(
                "SELECT * FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' AND actor_user_id IS NULL AND metadata->>'email_hmac' IS NOT NULL "
                        + "ORDER BY created_at DESC LIMIT 1");
        assertThat(unknown).hasSize(1);
        assertThat(unknown.get(0).get("metadata").toString()).doesNotContain(ghost).doesNotContain("clave-que-no-debe-quedar");

        assertThat(admin.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = 'AUTH_LOGOUT' AND actor_user_id = ? AND tenant_id = ?",
                Integer.class, store.owner().id(), store.tenantId())).isEqualTo(1);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE metadata::text ILIKE '%clave-%'", Integer.class))
                .as("ninguna contrasena en auditoria").isZero();
    }

    @Test
    void blockedAttemptsAreAudited() {
        String ghost = "bloqueo-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 6; i++) {
            attempt(ghost, "x");
        }
        assertThat(admin.queryForObject(
                "SELECT count(*) FROM audit_log WHERE action = 'AUTH_LOGIN_BLOCKED' AND outcome = 'DENIED' "
                        + "AND metadata->>'scope' = 'account'", Integer.class)).isGreaterThanOrEqualTo(1);
    }

    @Test
    void passwordHashIsArgon2idWithVersionedPrefix() {
        TestData.Bookstore store = data.createBookstore();
        String hash = admin.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, store.owner().id());
        assertThat(hash).startsWith("{argon2id-v1}$argon2id$v=19$m=19456,t=2,p=1$");
    }

    @Test
    void passwordWithOldParametersIsRehashedAtLogin() {
        TestData.Bookstore store = data.createBookstore();
        // Hash Argon2id con menos memoria que la configuracion vigente
        @SuppressWarnings("deprecation")
        String weak = "{argon2id-v1}" + new org.springframework.security.crypto.argon2.Argon2PasswordEncoder(16, 32, 1, 4096, 1)
                .encode(TestData.PASSWORD);
        admin.update("UPDATE app_user SET password_hash = ? WHERE id = ?", weak, store.owner().id());

        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(200);

        String upgraded = admin.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, store.owner().id());
        assertThat(upgraded).startsWith("{argon2id-v1}$argon2id$v=19$m=19456,t=2,p=1$").isNotEqualTo(weak);
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(200);
    }
}
