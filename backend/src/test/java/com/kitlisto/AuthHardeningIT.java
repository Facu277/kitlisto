package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Autenticacion bajo ataque: respuestas indistinguibles, fijacion de sesion, contador de fallos y auditoria sin PII. */
class AuthHardeningIT extends AbstractApiIT {

    private ApiClient.Response attempt(String email, String password) {
        ApiClient api = client();
        api.fetchCsrf();
        return api.postJson("/api/v1/auth/login", loginBody(email, password));
    }

    private static String withoutRequestId(String body) {
        return body.replaceAll("\"requestId\"\\s*:\\s*\"[^\"]*\"", "\"requestId\":\"-\"")
                .replaceAll("\"instance\"\\s*:\\s*\"urn:uuid:[^\"]*\"", "\"instance\":\"-\"");
    }

    private static Map<String, String> comparableHeaders(ApiClient.Response response) {
        Map<String, String> headers = new TreeMap<>();
        response.headers().forEach((name, values) -> {
            String key = name.toLowerCase();
            if (!key.equals("date") && !key.equals("x-request-id")) {
                headers.put(key, String.join(",", values));
            }
        });
        return headers;
    }

    private int auditCountContaining(String needle) {
        return admin.queryForObject("SELECT count(*) FROM audit_log WHERE position(lower(?) in lower(to_jsonb(audit_log)::text)) > 0",
                Integer.class, needle);
    }

    // ------------------------------------------------------------------ respuestas indistinguibles

    @Test
    void everyCredentialFailureIsByteIdenticalExceptForTheRequestId() {
        TestData.Bookstore store = data.createBookstore();
        TestData.User disabled = data.createUser("baja-" + UUID.randomUUID() + "@example.test", "DISABLED");
        data.addMembership(store.tenantId(), disabled.id(), "BOOKSTORE_STAFF");
        TestData.User orphan = data.createUser("huerfano-" + UUID.randomUUID() + "@example.test", "ACTIVE");
        TestData.Bookstore suspended = data.createBookstore();
        admin.update("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?", suspended.tenantId());

        Map<String, ApiClient.Response> failures = new java.util.LinkedHashMap<>();
        failures.put("password incorrecta", attempt(store.owner().email(), "Incorrecta-" + UUID.randomUUID()));
        failures.put("usuario inexistente", attempt("no-existe-" + UUID.randomUUID() + "@example.test", TestData.PASSWORD));
        failures.put("usuario deshabilitado (clave correcta)", attempt(disabled.email(), TestData.PASSWORD));
        failures.put("usuario sin membresia", attempt(orphan.email(), TestData.PASSWORD));
        failures.put("libreria suspendida", attempt(suspended.owner().email(), TestData.PASSWORD));

        ApiClient.Response reference = failures.get("password incorrecta");
        failures.forEach((name, response) -> {
            assertThat(response.status()).as(name).isEqualTo(401);
            assertThat(withoutRequestId(response.body())).as("cuerpo: " + name).isEqualTo(withoutRequestId(reference.body()));
            assertThat(response.body().length()).as("largo del cuerpo: " + name).isEqualTo(reference.body().length());
            assertThat(comparableHeaders(response)).as("cabeceras: " + name).isEqualTo(comparableHeaders(reference));
        });
        assertThat(withoutRequestId(reference.body())).doesNotContain(store.owner().email()).doesNotContain("password")
                .doesNotContain("usuario").doesNotContain("deshabilitad").doesNotContain("suspend");
    }

    @Test
    void blockedResponsesDoNotRevealWhetherTheAccountExists() {
        TestData.Bookstore store = data.createBookstore();
        String ghost = "fantasma-" + UUID.randomUUID() + "@example.test";
        for (int i = 0; i < 5; i++) {
            attempt(store.owner().email(), "mala-" + i);
            attempt(ghost, "mala-" + i);
        }

        ApiClient.Response existing = attempt(store.owner().email(), TestData.PASSWORD);
        ApiClient.Response missing = attempt(ghost, TestData.PASSWORD);

        assertThat(existing.status()).isEqualTo(429);
        assertThat(missing.status()).isEqualTo(429);
        assertThat(withoutRequestId(existing.body())).isEqualTo(withoutRequestId(missing.body()));
        assertThat(existing.header("Retry-After")).isPresent();
        assertThat(missing.header("Retry-After")).isPresent();
        assertThat(Math.abs(Long.parseLong(existing.header("Retry-After").get())
                - Long.parseLong(missing.header("Retry-After").get()))).isLessThanOrEqualTo(2);
        assertThat(existing.header("Content-Type")).hasValueSatisfying(v -> assertThat(v).startsWith("application/problem+json"));
    }

    @Test
    void failedAttemptsForDisabledOrSuspendedAccountsCreateNoSessionAndNoSuccessAudit() {
        TestData.Bookstore store = data.createBookstore();
        TestData.User disabled = data.createUser("baja-" + UUID.randomUUID() + "@example.test", "DISABLED");
        data.addMembership(store.tenantId(), disabled.id(), "BOOKSTORE_STAFF");

        ApiClient.Response response = attempt(disabled.email(), TestData.PASSWORD);

        assertThat(response.status()).isEqualTo(401);
        assertThat(response.all("Set-Cookie")).noneMatch(c -> c.startsWith("KL_SESSION"));
        assertThat(admin.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Integer.class,
                disabled.id().toString())).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE actor_user_id = ? AND action = 'AUTH_LOGIN_SUCCEEDED'",
                Integer.class, disabled.id())).isZero();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE actor_user_id = ? AND action = 'AUTH_LOGIN_FAILED'",
                Integer.class, disabled.id())).isEqualTo(1);
    }

    // ------------------------------------------------------------------ fijacion de sesion

    @Test
    void nothingCreatesASessionBeforeLoginSoThereIsNothingToFixate() {
        ApiClient api = client();

        ApiClient.Response csrf = api.get("/api/v1/auth/csrf");
        ApiClient.Response me = api.get("/api/v1/auth/me");
        ApiClient.Response failed = api.postJson("/api/v1/auth/login", loginBody("x@example.test", "y"));

        for (ApiClient.Response response : List.of(csrf, me, failed)) {
            assertThat(response.all("Set-Cookie")).noneMatch(c -> c.startsWith("KL_SESSION"));
        }
    }

    @Test
    void sessionIdPlantedByAnAttackerIsNeverAdoptedAtLogin() {
        TestData.Bookstore store = data.createBookstore();
        String planted = Base64.getEncoder().encodeToString(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8));
        ApiClient victim = client();
        victim.setCookie("KL_SESSION", planted);

        ApiClient.Response login = victim.login(store.owner().email(), TestData.PASSWORD);

        assertThat(login.status()).isEqualTo(200);
        assertThat(victim.cookie("KL_SESSION")).as("id emitido en el login").isNotEqualTo(planted);
        ApiClient attacker = client();
        attacker.setCookie("KL_SESSION", planted);
        assertThat(attacker.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(attacker.get("/api/v1/bookstore/catalog/products").status()).isEqualTo(401);
    }

    @Test
    void everyLoginIssuesAFreshSessionIdAndInvalidatesTheOneItReplaces() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient api = client();
        api.login(store.owner().email(), TestData.PASSWORD);
        String first = api.cookie("KL_SESSION");
        String firstCsrf = api.cookie("XSRF-TOKEN");

        api.postJson("/api/v1/auth/login", loginBody(store.owner().email(), TestData.PASSWORD));
        String second = api.cookie("KL_SESSION");

        assertThat(second).isNotEqualTo(first);
        assertThat(api.cookie("XSRF-TOKEN")).isNotEqualTo(firstCsrf);
        ApiClient old = client();
        old.setCookie("KL_SESSION", first);
        assertThat(old.get("/api/v1/auth/me").status()).as("el id anterior ya no sirve").isEqualTo(401);
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(200);
    }

    // ------------------------------------------------------------------ contador de fallos

    @Test
    void aSuccessfulLoginResetsTheAccountFailureCounter() {
        TestData.Bookstore store = data.createBookstore();
        for (int i = 0; i < 4; i++) {
            assertThat(attempt(store.owner().email(), "mala-" + i).status()).isEqualTo(401);
        }
        assertThat(attempt(store.owner().email(), TestData.PASSWORD).status()).as("4 fallos: aun no bloquea").isEqualTo(200);
        for (int i = 0; i < 4; i++) {
            assertThat(attempt(store.owner().email(), "otra-" + i).status()).isEqualTo(401);
        }
        assertThat(attempt(store.owner().email(), TestData.PASSWORD).status()).as("el contador volvio a cero").isEqualTo(200);
    }

    @Test
    void accountKeyIsNormalizedSoCaseOrWhitespaceVariantsShareTheSameCounter() {
        TestData.Bookstore store = data.createBookstore();
        String email = store.owner().email();
        List<String> variants = List.of(email, email.toUpperCase(), "  " + email + " ", email.toUpperCase(), email);
        for (String variant : variants) {
            assertThat(attempt(variant, "mala").status()).isEqualTo(401);
        }

        assertThat(attempt(email, TestData.PASSWORD).status()).isEqualTo(429);
    }

    // ------------------------------------------------------------------ auditoria sin PII

    @Test
    void auditTrailNeverContainsEmailPasswordSessionIdOrCsrfToken() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 12);
        TestData.User user = data.createUser("canario" + unique + "@example.test", "ACTIVE");
        data.addMembership(data.createBookstore().tenantId(), user.id(), "BOOKSTORE_STAFF");
        String wrongPassword = "Clave-Erronea-" + unique;

        assertThat(attempt(user.email(), wrongPassword).status()).isEqualTo(401);
        assertThat(attempt("fantasma" + unique + "@example.test", wrongPassword).status()).isEqualTo(401);
        ApiClient api = loggedIn(user.email());
        String sessionCookie = api.cookie("KL_SESSION");
        String csrf = api.cookie("XSRF-TOKEN");
        String rawSessionId = admin.queryForObject("SELECT session_id FROM spring_session WHERE principal_name = ?",
                String.class, user.id().toString());
        api.get("/api/v1/auth/me");
        api.postJson("/api/v1/auth/logout", null);
        for (int i = 0; i < 6; i++) {
            attempt("bloqueo" + unique + "@example.test", wrongPassword); // genera AUTH_LOGIN_BLOCKED
        }

        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE metadata->>'email_hmac' IS NOT NULL AND created_at > now() - interval '5 minutes'",
                Integer.class)).as("hay eventos que revisar").isPositive();
        for (String secret : List.of(user.email(), "canario" + unique, "fantasma" + unique, "bloqueo" + unique,
                wrongPassword, TestData.PASSWORD, sessionCookie, rawSessionId, csrf, "argon2")) {
            assertThat(auditCountContaining(secret)).as("la auditoria contiene '%s'", secret.length() > 8 ? secret.substring(0, 8) + "..." : secret)
                    .isZero();
        }
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE actor_user_id = ?", Integer.class, user.id()))
                .as("auditoria de este usuario (fallo, exito, logout)").isGreaterThanOrEqualTo(3);
    }

    @Test
    void emailPseudonymIsKeyedDeterministicAndPerEmail() throws Exception {
        String unique = UUID.randomUUID().toString().substring(0, 10);
        String emailA = "pseudo-a-" + unique + "@example.test";
        String emailB = "pseudo-b-" + unique + "@example.test";

        attempt(emailA, "x");
        attempt(emailA.toUpperCase(), "x");
        attempt(emailB, "x");

        // No conocemos el algoritmo exacto: se leen los valores registrados y se comparan relaciones.
        List<String> all = admin.queryForList("SELECT metadata->>'email_hmac' FROM audit_log WHERE action = 'AUTH_LOGIN_FAILED' "
                + "AND actor_user_id IS NULL ORDER BY created_at DESC LIMIT 3", String.class);
        assertThat(all).hasSize(3);
        String forB = all.get(0);
        String forAUpper = all.get(1);
        String forA = all.get(2);
        assertThat(forA).as("mismo email (normalizado) => mismo seudonimo").isEqualTo(forAUpper);
        assertThat(forA).as("emails distintos => seudonimos distintos").isNotEqualTo(forB);
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        String plainSha = HexFormat.of().formatHex(sha.digest(emailA.getBytes(StandardCharsets.UTF_8)));
        assertThat(forA).as("no es un hash simple sin clave").isNotEqualToIgnoringCase(plainSha)
                .isNotEqualTo(Base64.getEncoder().encodeToString(sha.digest(emailA.getBytes(StandardCharsets.UTF_8))))
                .doesNotContain(emailA).doesNotContain("@");
    }
}
