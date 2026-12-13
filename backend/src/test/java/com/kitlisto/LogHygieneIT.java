package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Los logs no deben contener contrasenas, cookies, ids de sesion, tokens CSRF ni emails en claro, ni siquiera con los
 * niveles de depuracion del perfil local (com.kitlisto=DEBUG) o con el DEBUG de Spring Security/Web/Session activado.
 */
@ExtendWith(OutputCaptureExtension.class)
class LogHygieneIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/catalog/products";

    @Autowired
    private LoggingSystem loggingSystem;

    /** credentials: claves, emails, cookies y CSRF; sessionIds: id crudo de sesion; businessText: textos libres del catalogo. */
    private record Secrets(List<String> credentials, List<String> sessionIds, List<String> businessText) {
        List<String> all() {
            List<String> all = new ArrayList<>(credentials);
            all.addAll(sessionIds);
            all.addAll(businessText);
            return all;
        }
    }

    /** Recorre login ok/fallido/bloqueado/malformado, catalogo, errores, revocacion y logout. Devuelve todo lo que no debe loguearse. */
    private Secrets exercise() {
        String unique = UUID.randomUUID().toString().substring(0, 10);
        TestData.Bookstore store = data.createBookstore();
        TestData.Bookstore other = data.createBookstore();
        List<String> secrets = new ArrayList<>();
        List<String> sessionIds = new ArrayList<>();
        List<String> businessText = new ArrayList<>();
        String wrongPassword = "ClaveErronea-" + unique;
        String ghostEmail = "fantasma-" + unique + "@example.test";
        secrets.add(wrongPassword);
        secrets.add(ghostEmail);
        secrets.add(store.owner().email());
        secrets.add(store.staff().email());
        secrets.add(TestData.PASSWORD);

        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        anonymous.postJson("/api/v1/auth/login", loginBody(store.owner().email(), wrongPassword));
        anonymous.postJson("/api/v1/auth/login", loginBody(ghostEmail, wrongPassword));
        anonymous.postJson("/api/v1/auth/login", "{\"email\":\"" + ghostEmail + "\",\"password\":\"" + wrongPassword + "\", roto");
        anonymous.postJson("/api/v1/auth/login", loginBody("", wrongPassword));
        anonymous.postJson("/api/v1/auth/login", "{\"email\":\"" + ghostEmail + "\",\"password\":\"" + wrongPassword
                + "\",\"tenantId\":\"" + other.tenantId() + "\"}");
        for (int i = 0; i < 6; i++) {
            anonymous.postJson("/api/v1/auth/login", loginBody(ghostEmail, wrongPassword)); // el 6.o: 429
        }

        ApiClient owner = loggedIn(store.owner().email());
        ApiClient staff = loggedIn(store.staff().email());
        for (ApiClient api : List.of(owner, staff)) {
            secrets.add(api.cookie("KL_SESSION"));
            secrets.add(api.cookie("XSRF-TOKEN"));
        }
        sessionIds.addAll(admin.queryForList("SELECT session_id FROM spring_session WHERE principal_name IN (?, ?)", String.class,
                store.owner().id().toString(), store.staff().id().toString()));
        sessionIds.addAll(admin.queryForList("SELECT primary_id FROM spring_session WHERE principal_name IN (?, ?)", String.class,
                store.owner().id().toString(), store.staff().id().toString()));

        String canaryName = "Nombre-Canario-" + unique;
        String canaryDescription = "Descripcion-Canaria-" + unique;
        businessText.add(canaryName);
        businessText.add(canaryDescription);
        String sku = "LOG-" + unique;
        String id = owner.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"" + canaryName + "\",\"description\":\""
                + canaryDescription + "\",\"price\":10}").json().get("id").asString();
        owner.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"" + canaryName + "\",\"price\":10}");   // 409
        owner.postJson(BASE, "{\"sku\":\"" + sku + "\",\"name\":\"" + canaryName + "\",\"price\":-5}");   // 400
        owner.patchJson(BASE + "/" + id, "{\"description\":\"" + canaryDescription + "-2\"}");
        owner.get(BASE + "/" + id);
        owner.get(BASE + "/" + UUID.randomUUID());
        owner.get(BASE, "X-Tenant-Id", other.tenantId().toString());
        staff.postJson(BASE, "{\"sku\":\"" + sku + "-s\",\"name\":\"" + canaryName + "\",\"price\":10}");  // 403
        owner.get("/api/v1/auth/me");
        owner.delete(BASE + "/" + id);
        businessText.add(canaryDescription + "-2");

        admin.update("DELETE FROM tenant_membership WHERE user_id = ?", store.staff().id());
        staff.get(BASE); // revocacion de sesion (se loguea)
        owner.postJson("/api/v1/auth/logout", null);
        owner.get("/api/v1/auth/me");
        return new Secrets(secrets, sessionIds, businessText);
    }

    private static void assertNoSecrets(CapturedOutput output, List<String> forbidden) {
        String all = output.getAll();
        assertThat(all).as("la captura de logs debe tener contenido de la aplicacion").contains("Login bloqueado");
        List<String> lines = all.lines().toList();
        List<String> leaks = new ArrayList<>();
        for (String secret : forbidden) {
            for (String line : lines) {
                if (line.contains(secret)) {
                    int at = line.indexOf(secret);
                    leaks.add("secreto " + secret.substring(0, Math.min(6, secret.length())) + "... en: "
                            + line.substring(Math.max(0, at - 160), Math.min(line.length(), at + secret.length() + 40)));
                }
            }
        }
        assertThat(leaks).as("el log contiene secretos/PII").isEmpty();
        assertThat(all).doesNotContain("KL_SESSION=").doesNotContain("XSRF-TOKEN=").doesNotContain("Set-Cookie:")
                .doesNotContain("Cookie:").doesNotContain("X-XSRF-TOKEN:").doesNotContain("argon2");
        // LoginRequest.toString() enmascara: "password=***" es lo unico admitido
        assertThat(all).doesNotContainPattern("password=(?!\\*\\*\\*)").doesNotContainPattern("email=(?!\\*\\*\\*)[^\\s,\\]]+@");
    }

    @Test
    void localProfileLogLevelsLeakNoPasswordCookieSessionIdOrEmail(CapturedOutput output) {
        loggingSystem.setLogLevel("com.kitlisto", LogLevel.DEBUG); // igual que application-local.yml
        try {
            assertNoSecrets(output, exercise().all());
        } finally {
            loggingSystem.setLogLevel("com.kitlisto", null);
        }
    }

    private static final List<String> FRAMEWORK_LOGGERS = List.of("com.kitlisto", "org.springframework.security",
            "org.springframework.web", "org.springframework.session", "org.springframework.jdbc",
            "org.springframework.transaction");

    @Test
    void frameworkDebugLoggingLeaksNoPasswordCookieCsrfTokenOrEmail(CapturedOutput output) {
        FRAMEWORK_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        try {
            assertNoSecrets(output, exercise().credentials());
        } finally {
            FRAMEWORK_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        }
    }

    /**
     * Corregido (antes con DEBUG de frameworks, que NO es la configuracion de ningun perfil):
     * SecurityContextLogoutHandler registra "Invalidated session {id}" con el id crudo de sesion (equivale a la cookie
     * decodificada) y RequestResponseBodyMethodProcessor registra el toString() de los DTO de catalogo con nombre y
     * descripcion. Prueba habilitada: logout manual y toString() enmascarado.
     */
    @Test
    void frameworkDebugLoggingLeaksNoSessionIdOrCatalogText(CapturedOutput output) {
        FRAMEWORK_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        try {
            Secrets secrets = exercise();
            List<String> forbidden = new ArrayList<>(secrets.sessionIds());
            forbidden.addAll(secrets.businessText());
            assertNoSecrets(output, forbidden);
        } finally {
            FRAMEWORK_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        }
    }
}
