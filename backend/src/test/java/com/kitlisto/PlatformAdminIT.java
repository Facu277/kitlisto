package com.kitlisto;

import com.kitlisto.providers.EmailSender;
import com.kitlisto.providers.fake.FakeEmailSender;
import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Administracion de plataforma (6a): login del admin con segundo factor (TOTP), separacion de areas, altas con
 * invitacion de un solo uso, verificacion/suspension/reactivacion, baja de usuarios y visor de auditoria.
 */
class PlatformAdminIT extends AbstractApiIT {

    private static final String TENANTS = "/api/v1/admin/tenants";
    private static final String INVITATION = "/api/v1/account/invitations/current";
    private static final String NEW_PASSWORD = "Activada-Sintetica-456";

    @Autowired
    private FakeEmailSender email;

    private record Admin(UUID id, String email, ApiClient api, byte[] secret) {
    }

    // ------------------------------------------------------------------ helpers

    private UUID createAdminUser(String emailAddress) {
        UUID id = UUID.randomUUID();
        admin.update("INSERT INTO app_user (id, email, password_hash, display_name, status, platform_role, data_origin) "
                        + "VALUES (?, ?, ?, 'Admin de prueba', 'ACTIVE', 'PLATFORM_ADMIN', 'synthetic')",
                id, emailAddress, passwordEncoder.encode(TestData.PASSWORD));
        return id;
    }

    /** Admin nuevo con el segundo factor ya configurado y una sesion con acceso de admin. */
    private Admin verifiedAdmin() {
        String address = "admin-" + UUID.randomUUID().toString().substring(0, 8) + "@example.test";
        UUID id = createAdminUser(address);
        ApiClient api = client();
        assertThat(api.login(address, TestData.PASSWORD).status()).isEqualTo(200);
        byte[] secret = base32Decode(api.postJson("/api/v1/auth/mfa/setup", null).json().get("secret").asString());
        assertThat(api.postJson("/api/v1/auth/mfa/confirm", code(secret, 0)).status()).isEqualTo(200);
        return new Admin(id, address, api, secret);
    }

    private String code(byte[] secret, int stepOffset) {
        long step = Math.floorDiv(clock.instant().getEpochSecond(), 30) + stepOffset;
        return "{\"code\":\"" + totp(secret, step) + "\"}";
    }

    private static String totp(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format("%06d", binary % 1_000_000);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static byte[] base32Decode(String text) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }

    private static String loginWithCode(String address, String password, String code) {
        return "{\"email\":\"" + address + "\",\"password\":\"" + password + "\",\"totpCode\":\"" + code + "\"}";
    }

    private static String newTenant(String kind, String slug, String responsibleEmail, boolean verified) {
        return "{\"kind\":\"" + kind + "\",\"name\":\"Cuenta " + slug + "\",\"slug\":\"" + slug
                + "\",\"responsibleName\":\"Responsable ficticio\",\"responsibleEmail\":\"" + responsibleEmail
                + "\",\"verified\":" + verified + "}";
    }

    private static String reason(String reason, String note) {
        return note == null ? "{\"reason\":\"" + reason + "\"}"
                : "{\"reason\":\"" + reason + "\",\"note\":\"" + note + "\"}";
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String invitationToken(String recipient) {
        List<FakeEmailSender.OutboxEntry> sent = email.outbox().stream()
                .filter(e -> e.recipient().equals(recipient)
                        && e.subject().equals(EmailSender.Template.ACCOUNT_INVITATION.subject()))
                .toList();
        assertThat(sent).isNotEmpty();
        String url = sent.getLast().actionUrl();
        assertThat(url).startsWith("/activar/");
        return url.substring("/activar/".length());
    }

    // ------------------------------------------------------------------ sesion y segundo factor

    @Test
    void adminMustSetUpTotpBeforeAnyAdminAccessAndThenNeedsACodeOnEveryLogin() {
        String address = "admin-" + suffix() + "@example.test";
        createAdminUser(address);
        ApiClient api = client();
        ApiClient.Response login = api.login(address, TestData.PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.json().get("role").asString()).isEqualTo("PLATFORM_ADMIN");
        assertThat(login.json().get("mfaSetupRequired").asBoolean()).isTrue();
        assertThat(login.json().get("tenant").isNull()).isTrue();

        // Sin segundo factor: ni admin ni areas de tenant.
        assertThat(api.get(TENANTS).status()).isEqualTo(403);
        assertThat(api.get("/api/v1/bookstore/catalog/products").status()).isEqualTo(403);
        assertThat(api.get("/api/v1/auth/me").json().get("mfaSetupRequired").asBoolean()).isTrue();

        JsonNode setup = api.postJson("/api/v1/auth/mfa/setup", null).json();
        assertThat(setup.get("otpauthUri").asString()).startsWith("otpauth://totp/KitListo").contains("issuer=KitListo");
        byte[] secret = base32Decode(setup.get("secret").asString());
        assertThat(admin.queryForObject("SELECT mfa_secret_enc FROM app_user WHERE lower(email) = ?", String.class, address))
                .as("el secreto se guarda cifrado").doesNotContain(setup.get("secret").asString());

        ApiClient.Response wrong = api.postJson("/api/v1/auth/mfa/confirm", "{\"code\":\"000000\"}");
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.json().get("code").asString()).isEqualTo("MFA_INVALID");
        ApiClient.Response confirmed = api.postJson("/api/v1/auth/mfa/confirm", code(secret, 0));
        assertThat(confirmed.status()).isEqualTo(200);
        assertThat(confirmed.json().get("mfaSetupRequired").asBoolean()).isFalse();
        assertThat(api.get(TENANTS).status()).isEqualTo(200);
        assertThat(api.postJson("/api/v1/auth/mfa/setup", null).status()).as("ya configurado").isEqualTo(403);
        assertThat(api.postJson("/api/v1/auth/logout", null).status()).isEqualTo(204);

        ApiClient second = client();
        ApiClient.Response withoutCode = second.login(address, TestData.PASSWORD);
        assertThat(withoutCode.status()).isEqualTo(401);
        assertThat(withoutCode.json().get("code").asString()).isEqualTo("AUTH_MFA_REQUIRED");
        second.fetchCsrf();
        String sameStep = totp(secret, Math.floorDiv(clock.instant().getEpochSecond(), 30));
        assertThat(second.postJson("/api/v1/auth/login", loginWithCode(address, TestData.PASSWORD, sameStep)).status())
                .as("el codigo ya usado no se acepta de nuevo").isEqualTo(401);
        assertThat(second.postJson("/api/v1/auth/login", loginWithCode(address, "Otra-Clave-999", "123456")).json()
                .get("code").asString()).isEqualTo("AUTH_INVALID_CREDENTIALS");
        clock.advance(Duration.ofSeconds(30));
        String next = totp(secret, Math.floorDiv(clock.instant().getEpochSecond(), 30));
        ApiClient.Response ok = second.postJson("/api/v1/auth/login", loginWithCode(address, TestData.PASSWORD, next));
        assertThat(ok.status()).isEqualTo(200);
        assertThat(ok.json().get("mfaSetupRequired").asBoolean()).isFalse();
        assertThat(second.get(TENANTS).status()).isEqualTo(200);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'AUTH_MFA_ENABLED' "
                + "AND actor_user_id = (SELECT id FROM app_user WHERE lower(email) = ?)", Integer.class, address)).isOne();
    }

    @Test
    void fiveWrongSetupCodesEndTheSession() {
        String address = "admin-" + suffix() + "@example.test";
        createAdminUser(address);
        ApiClient api = client();
        api.login(address, TestData.PASSWORD);
        api.postJson("/api/v1/auth/mfa/setup", null);
        for (int i = 0; i < 4; i++) {
            assertThat(api.postJson("/api/v1/auth/mfa/confirm", "{\"code\":\"000000\"}").status()).isEqualTo(400);
        }
        api.postJson("/api/v1/auth/mfa/confirm", "{\"code\":\"000000\"}");
        assertThat(api.get("/api/v1/auth/me").status()).isEqualTo(401);
    }

    @Test
    void adminAndTenantAreasAreSeparated() {
        Admin root = verifiedAdmin();
        TestData.Bookstore store = data.createBookstore();
        assertThat(root.api().get("/api/v1/bookstore/catalog/products").status()).isEqualTo(403);
        assertThat(root.api().get("/api/v1/institutions/me").status()).isEqualTo(403);
        ApiClient owner = loggedIn(store.owner().email());
        assertThat(owner.get(TENANTS).status()).isEqualTo(403);
        assertThat(owner.get("/api/v1/admin/audit").status()).isEqualTo(403);
        assertThat(owner.postJson(TENANTS, newTenant("BOOKSTORE", "x-" + suffix(), "x@example.test", false)).status())
                .isEqualTo(403);
        assertThat(client().get(TENANTS).status()).isEqualTo(401);
        assertThat(root.api().get("/api/v1/auth/me").json().get("role").asString()).isEqualTo("PLATFORM_ADMIN");
    }

    @Test
    void adminSessionEndsAfterEightHoursAndWhenTheAdminIsDisabled() {
        Admin root = verifiedAdmin();
        clock.advance(Duration.ofHours(8).plusMinutes(1));
        assertThat(root.api().get(TENANTS).status()).isEqualTo(401);

        Admin other = verifiedAdmin();
        admin.update("UPDATE app_user SET status = 'DISABLED' WHERE id = ?", other.id());
        assertThat(other.api().get(TENANTS).status()).isEqualTo(401);
    }

    // ------------------------------------------------------------------ altas e invitaciones

    @Test
    void createdBookstoreGetsAOneTimeInvitationAndItsOwnerSetsThePassword() {
        Admin root = verifiedAdmin();
        String slug = "alta-" + suffix();
        String owner = "responsable-" + slug + "@example.test";
        ApiClient.Response created = root.api().postJson(TENANTS, newTenant("BOOKSTORE", slug, owner, false));
        assertThat(created.status()).isEqualTo(201);
        JsonNode tenant = created.json().get("tenant");
        assertThat(tenant.get("status").asString()).isEqualTo("PENDING");
        assertThat(tenant.get("invitation").asString()).isEqualTo("PENDING");
        assertThat(created.json().get("members").get(0).get("role").asString()).isEqualTo("BOOKSTORE_OWNER");
        String tenantId = tenant.get("id").asString();

        assertThat(client().login(owner, TestData.PASSWORD).status()).as("sin activar no hay contrasena").isEqualTo(401);
        String token = invitationToken(owner);
        assertThat(admin.queryForObject("SELECT count(*) FROM account_invitation WHERE token_hash = ?", Integer.class,
                token)).as("solo se guarda el hash").isZero();

        ApiClient visitor = client();
        JsonNode view = visitor.get(INVITATION, "X-Invitation-Token", token).json();
        assertThat(view.get("tenantName").asString()).isEqualTo("Cuenta " + slug);
        assertThat(view.has("email")).isFalse();
        visitor.fetchCsrf();
        ApiClient.Response weak = visitor.postJson(INVITATION + "/accept", "{\"password\":\"corta\"}",
                "X-Invitation-Token", token);
        assertThat(weak.status()).isEqualTo(400);
        assertThat(weak.json().get("code").asString()).isEqualTo("PASSWORD_INVALID");
        assertThat(visitor.postJson(INVITATION + "/accept", "{\"password\":\"" + NEW_PASSWORD + "\"}",
                "X-Invitation-Token", token).status()).isEqualTo(204);
        assertThat(visitor.postJson(INVITATION + "/accept", "{\"password\":\"" + NEW_PASSWORD + "\"}",
                "X-Invitation-Token", token).status()).as("un solo uso").isEqualTo(404);
        assertThat(visitor.get(INVITATION, "X-Invitation-Token", token).status()).isEqualTo(404);

        ApiClient ownerApi = client();
        ApiClient.Response login = ownerApi.login(owner, NEW_PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.json().get("role").asString()).isEqualTo("BOOKSTORE_OWNER");
        assertThat(login.json().get("tenant").get("status").asString()).isEqualTo("PENDING");
        assertThat(login.json().has("mfaSetupRequired")).isFalse();

        JsonNode detail = root.api().get(TENANTS + "/" + tenantId).json();
        assertThat(detail.get("tenant").get("invitation").asString()).isEqualTo("ACCEPTED");
        assertThat(root.api().postJson(TENANTS + "/" + tenantId + "/invitation", null).json().get("code").asString())
                .isEqualTo("INVITATION_NOT_PENDING");
        assertThat(admin.queryForList("SELECT action FROM audit_log WHERE tenant_id = ?::uuid ORDER BY created_at",
                String.class, tenantId)).contains("ADMIN_TENANT_CREATED", "ACCOUNT_ACTIVATED", "AUTH_LOGIN_SUCCEEDED");
    }

    @Test
    void resendingTheInvitationInvalidatesThePreviousLinkAndExpiredLinksDoNotWork() {
        Admin root = verifiedAdmin();
        String slug = "escuela-" + suffix();
        String responsible = "direccion-" + slug + "@example.test";
        JsonNode created = root.api().postJson(TENANTS, newTenant("INSTITUTION", slug, responsible, true)).json();
        assertThat(created.get("tenant").get("status").asString()).isEqualTo("VERIFIED");
        assertThat(created.get("members").get(0).get("role").asString()).isEqualTo("INSTITUTION_ADMIN");
        String tenantId = created.get("tenant").get("id").asString();
        String first = invitationToken(responsible);

        assertThat(root.api().postJson(TENANTS + "/" + tenantId + "/invitation", null).status()).isEqualTo(200);
        String second = invitationToken(responsible);
        assertThat(second).isNotEqualTo(first);
        ApiClient visitor = client();
        assertThat(visitor.get(INVITATION, "X-Invitation-Token", first).status()).isEqualTo(404);
        assertThat(visitor.get(INVITATION, "X-Invitation-Token", second).status()).isEqualTo(200);

        admin.update("UPDATE account_invitation SET expires_at = now() - interval '1 minute' "
                + "WHERE tenant_id = ?::uuid AND used_at IS NULL AND revoked_at IS NULL", tenantId);
        assertThat(visitor.get(INVITATION, "X-Invitation-Token", second).status()).as("vencido").isEqualTo(404);
        assertThat(root.api().get(TENANTS + "/" + tenantId).json().get("tenant").get("invitation").asString())
                .isEqualTo("EXPIRED");
        assertThat(visitor.get(INVITATION, "X-Invitation-Token", "no-es-un-enlace").status()).isEqualTo(404);
    }

    @Test
    void duplicatesAndInvalidInputAreRejected() {
        Admin root = verifiedAdmin();
        TestData.Bookstore store = data.createBookstore();
        assertThat(root.api().postJson(TENANTS, newTenant("BOOKSTORE", store.slug(), "nuevo-" + suffix() + "@example.test",
                false)).json().get("code").asString()).isEqualTo("SLUG_TAKEN");
        assertThat(root.api().postJson(TENANTS, newTenant("BOOKSTORE", "otra-" + suffix(), store.owner().email().toUpperCase(),
                false)).json().get("code").asString()).isEqualTo("EMAIL_IN_USE");
        assertThat(root.api().postJson(TENANTS, newTenant("BOOKSTORE", "Mal Slug", "a@example.test", false)).status())
                .isEqualTo(400);
        assertThat(root.api().postJson(TENANTS, "{\"kind\":\"BOOKSTORE\",\"name\":\"X\",\"slug\":\"x-" + suffix()
                + "\",\"responsibleName\":\"R\",\"responsibleEmail\":\"r@example.test\",\"tenantId\":\""
                + store.tenantId() + "\"}").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ estados de la cuenta y usuarios

    @Test
    void suspendingCutsTheSessionsAndReactivatingRestoresTheVerifiedState() {
        Admin root = verifiedAdmin();
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String path = TENANTS + "/" + store.tenantId();

        assertThat(root.api().postJson(path + "/verify", reason("DOCUMENTACION_VERIFICADA", null)).json().get("code")
                .asString()).as("ya estaba verificada").isEqualTo("INVALID_TENANT_TRANSITION");
        assertThat(root.api().postJson(path + "/suspend", reason("OTRO", null)).status()).as("OTRO pide nota")
                .isEqualTo(400);
        JsonNode suspended = root.api().postJson(path + "/suspend", reason("INCUMPLIMIENTO", "Revision de prueba")).json();
        assertThat(suspended.get("tenant").get("status").asString()).isEqualTo("SUSPENDED");
        assertThat(owner.get("/api/v1/auth/me").status()).as("sesion cortada").isEqualTo(401);
        assertThat(client().login(store.staff().email(), TestData.PASSWORD).status()).isEqualTo(401);

        JsonNode reactivated = root.api().postJson(path + "/reactivate", reason("REVISION_SUPERADA", null)).json();
        assertThat(reactivated.get("tenant").get("status").asString()).isEqualTo("VERIFIED");
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(200);

        ApiClient.Response auditResponse = root.api().get("/api/v1/admin/audit?account=" + store.tenantId()
                + "&action=ADMIN_TENANT_SUSPENDED");
        assertThat(auditResponse.status()).as(auditResponse.body()).isEqualTo(200);
        JsonNode page = auditResponse.json();
        assertThat(page.get("totalElements").asInt()).isOne();
        JsonNode entry = page.get("items").get(0);
        assertThat(entry.get("actorUserId").asString()).isEqualTo(root.id().toString());
        assertThat(entry.get("metadata").get("reason").asString()).isEqualTo("INCUMPLIMIENTO");
        assertThat(entry.get("metadata").get("from").asString()).isEqualTo("VERIFIED");
    }

    @Test
    void pendingInstitutionIsVerifiedAndReactivationKeepsPendingIfItNeverWasVerified() {
        Admin root = verifiedAdmin();
        TestData.Institution pending = data.createInstitution("PENDING");
        String path = TENANTS + "/" + pending.tenantId();
        root.api().postJson(path + "/suspend", reason("DOCUMENTACION_PENDIENTE", null));
        assertThat(root.api().postJson(path + "/reactivate", reason("PEDIDO_DEL_TITULAR", null)).json().get("tenant")
                .get("status").asString()).isEqualTo("PENDING");
        JsonNode verified = root.api().postJson(path + "/verify", reason("DOCUMENTACION_VERIFICADA", null)).json();
        assertThat(verified.get("tenant").get("status").asString()).isEqualTo("VERIFIED");
        assertThat(verified.get("tenant").get("verifiedAt").isNull()).isFalse();
        assertThat(root.api().get(TENANTS + "?kind=INSTITUTION&status=VERIFIED&q=" + pending.slug()).json()
                .get("totalElements").asInt()).isOne();
    }

    @Test
    void disablingAUserCutsItsSessionAndAdminsCannotBeManaged() {
        Admin root = verifiedAdmin();
        TestData.Bookstore store = data.createBookstore();
        ApiClient staff = loggedIn(store.staff().email());
        assertThat(root.api().postJson("/api/v1/admin/users/" + store.staff().id() + "/disable",
                reason("SEGURIDAD", null)).status()).isEqualTo(204);
        assertThat(staff.get("/api/v1/auth/me").status()).isEqualTo(401);
        assertThat(client().login(store.staff().email(), TestData.PASSWORD).status()).isEqualTo(401);
        assertThat(root.api().postJson("/api/v1/admin/users/" + store.staff().id() + "/enable",
                reason("REVISION_SUPERADA", null)).status()).isEqualTo(204);
        assertThat(client().login(store.staff().email(), TestData.PASSWORD).status()).isEqualTo(200);

        Admin other = verifiedAdmin();
        assertThat(root.api().postJson("/api/v1/admin/users/" + other.id() + "/disable", reason("SEGURIDAD", null))
                .json().get("code").asString()).isEqualTo("USER_NOT_MANAGEABLE");
        assertThat(root.api().postJson("/api/v1/admin/users/" + root.id() + "/disable", reason("SEGURIDAD", null))
                .json().get("code").asString()).isEqualTo("USER_NOT_MANAGEABLE");
        JsonNode detail = root.api().get(TENANTS + "/" + store.tenantId()).json();
        assertThat(detail.get("members")).hasSize(2);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'ADMIN_USER_DISABLED' "
                + "AND entity_id = ? AND tenant_id = ?", Integer.class, store.staff().id(), store.tenantId())).isOne();
    }

    @Test
    void auditViewerShowsPlatformEventsAndFiltersByOutcomeAndDate() {
        Admin root = verifiedAdmin();
        String unknown = "nadie-" + suffix() + "@example.test";
        client().login(unknown, "Clave-Incorrecta-1");
        JsonNode failed = root.api().get("/api/v1/admin/audit?action=AUTH_LOGIN_FAILED&outcome=FAILURE&size=100").json();
        assertThat(failed.get("totalElements").asInt()).isPositive();
        JsonNode first = failed.get("items").get(0);
        assertThat(first.get("accountId").isNull()).isTrue();
        assertThat(first.get("metadata").has("email_hmac")).isTrue();
        assertThat(first.toString()).doesNotContain(unknown);
        assertThat(root.api().get("/api/v1/admin/audit?from=2000-01-01&to=2000-01-02").json().get("totalElements")
                .asInt()).isZero();
        assertThat(root.api().get("/api/v1/admin/audit?action=drop%20table").status()).isEqualTo(400);
        assertThat(root.api().get("/api/v1/admin/audit?size=500").status()).isEqualTo(400);
        assertThat(root.api().get("/api/v1/admin/audit?tenantId=" + UUID.randomUUID()).json().get("code").asString())
                .as("el filtro global de tenant sigue activo tambien para el admin").isEqualTo("TENANT_NOT_ALLOWED");
    }

    // ------------------------------------------------------------------ cambio de contrasena

    @Test
    void usersChangeTheirOwnPasswordKnowingTheCurrentOne() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient.Response wrong = owner.postJson("/api/v1/account/password",
                "{\"currentPassword\":\"No-Es-La-Clave-1\",\"newPassword\":\"" + NEW_PASSWORD + "\"}");
        assertThat(wrong.status()).isEqualTo(400);
        assertThat(wrong.json().get("code").asString()).isEqualTo("PASSWORD_INVALID");
        assertThat(owner.postJson("/api/v1/account/password",
                "{\"currentPassword\":\"" + TestData.PASSWORD + "\",\"newPassword\":\"corta\"}").status()).isEqualTo(400);
        assertThat(owner.postJson("/api/v1/account/password",
                "{\"currentPassword\":\"" + TestData.PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}").status())
                .isEqualTo(204);
        assertThat(client().login(store.owner().email(), TestData.PASSWORD).status()).isEqualTo(401);
        assertThat(client().login(store.owner().email(), NEW_PASSWORD).status()).isEqualTo(200);
        ApiClient anonymous = client();
        anonymous.fetchCsrf();
        assertThat(anonymous.postJson("/api/v1/account/password", "{}").status()).isEqualTo(401);
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'ACCOUNT_PASSWORD_CHANGED' "
                + "AND actor_user_id = ? AND tenant_id = ?", Integer.class, store.owner().id(), store.tenantId())).isOne();
    }

    @Test
    void theAdminSeesTheSimulatedMailboxToOperateTheDemoAndEachReadIsAudited() {
        Admin root = verifiedAdmin();
        String slug = "buzon-" + suffix();
        String owner = "owner-" + slug + "@example.test";
        assertThat(root.api().postJson(TENANTS, newTenant("BOOKSTORE", slug, owner, false)).status()).isEqualTo(201);
        String token = invitationToken(owner);

        ApiClient.Response read = root.api().postJson("/api/v1/admin/simulated-emails/read?limit=100", null);
        assertThat(read.status()).as(read.body()).isEqualTo(200);
        JsonNode mine = null;
        for (JsonNode e : read.json()) {
            if (("/activar/" + token).equals(e.get("actionUrl").asString())) {
                mine = e;
            }
        }
        assertThat(mine).as("la invitacion aparece en el buzon").isNotNull();
        assertThat(mine.get("template").asString()).isEqualTo("ACCOUNT_INVITATION");
        assertThat(mine.get("subject").asString()).isEqualTo(EmailSender.Template.ACCOUNT_INVITATION.subject());
        assertThat(read.body()).as("destinatario enmascarado").doesNotContain(owner);
        assertThat(mine.has("text")).as("sin cuerpo").isFalse();
        assertThat(admin.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'ADMIN_SIMULATED_EMAILS_READ' "
                + "AND actor_user_id = ?", Integer.class, root.id())).isOne();

        // Con el enlace del buzon, la cuenta se activa: la demo no depende de un email real.
        ApiClient visitor = client();
        visitor.fetchCsrf();
        assertThat(visitor.postJson(INVITATION + "/accept", "{\"password\":\"" + NEW_PASSWORD + "\"}",
                "X-Invitation-Token", token).status()).isEqualTo(204);
        assertThat(client().login(owner, NEW_PASSWORD).status()).isEqualTo(200);

        assertThat(root.api().postJson("/api/v1/admin/simulated-emails/read?limit=101", null).status()).isEqualTo(400);
        ApiClient bookstore = loggedIn(data.createBookstore().owner().email());
        assertThat(bookstore.postJson("/api/v1/admin/simulated-emails/read", null).status()).isEqualTo(403);
        assertThat(client().postJson("/api/v1/admin/simulated-emails/read", null).status()).isIn(401, 403);
    }
}
