package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.DbConnections;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import static com.kitlisto.testsupport.DbConnections.count;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Sucursales: roles, aislamiento entre librerias, validacion, archivado, auditoria y garantias de la base. */
class StoresIT extends AbstractApiIT {

    private static final String BASE = "/api/v1/bookstore/stores";

    private static String store(String name) {
        return "{\"name\":\"" + name + "\",\"addressLine\":\"Calle Ficticia 123\",\"city\":\"Ciudad Ejemplo\","
                + "\"province\":\"JUJUY\",\"pickupNotes\":\"Horario ficticio\"}";
    }

    private String create(ApiClient owner, String name) {
        ApiClient.Response created = owner.postJson(BASE, store(name));
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.json().get("id").asString();
    }

    @Test
    void ownerCreatesUpdatesListsAndArchivesStores() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());

        ApiClient.Response created = owner.postJson(BASE, store("  Sucursal Centro  "));
        assertThat(created.status()).isEqualTo(201);
        String id = created.json().get("id").asString();
        assertThat(created.header("Location")).hasValueSatisfying(v -> assertThat(v).endsWith(BASE + "/" + id));
        assertThat(created.json().get("name").asString()).isEqualTo("Sucursal Centro");
        assertThat(created.json().get("province").asString()).isEqualTo("JUJUY");
        assertThat(created.body()).doesNotContain("tenant");

        ApiClient.Response patched = owner.patchJson(BASE + "/" + id,
                "{\"city\":\"Otra Ciudad\",\"province\":\"SALTA\",\"pickupNotes\":\"\"}");
        assertThat(patched.status()).as(patched.body()).isEqualTo(200);
        assertThat(patched.json().get("city").asString()).isEqualTo("Otra Ciudad");
        assertThat(patched.json().get("pickupNotes").isNull()).as("notas vacias se borran").isTrue();
        assertThat(patched.json().get("name").asString()).isEqualTo("Sucursal Centro");

        String second = create(owner, "Sucursal Norte");
        JsonNode list = owner.get(BASE).json();
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("name").asString()).isEqualTo("Sucursal Centro");

        assertThat(owner.postJson(BASE + "/" + second + "/archive", null).status()).isEqualTo(204);
        assertThat(owner.postJson(BASE + "/" + second + "/archive", null).status()).as("idempotente").isEqualTo(204);
        assertThat(owner.get(BASE).json()).hasSize(1);
        assertThat(owner.get(BASE + "?includeArchived=true").json()).hasSize(2);
        ApiClient.Response editArchived = owner.patchJson(BASE + "/" + second, "{\"city\":\"X\"}");
        assertThat(editArchived.status()).isEqualTo(409);
        assertThat(editArchived.json().get("code").asString()).isEqualTo("STORE_ARCHIVED");

        List<String> actions = admin.queryForList("SELECT action FROM audit_log WHERE tenant_id = ? AND entity_type = 'store' "
                + "ORDER BY created_at", String.class, store.tenantId());
        assertThat(actions).containsExactly("STORE_CREATED", "STORE_UPDATED", "STORE_CREATED", "STORE_ARCHIVED");
        String metadata = String.join(" ", admin.queryForList("SELECT metadata::text FROM audit_log WHERE tenant_id = ? "
                + "AND entity_type = 'store'", String.class, store.tenantId()));
        assertThat(metadata).contains("changed_fields").doesNotContain("Ficticia", "Ciudad", "Horario", "Sucursal");
    }

    @Test
    void activeNamesAreUniqueIgnoringCaseAndArchivingFreesThem() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String first = create(owner, "Sucursal Centro");
        String other = create(owner, "Sucursal Sur");

        ApiClient.Response duplicate = owner.postJson(BASE, store("SUCURSAL CENTRO"));
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.json().get("code").asString()).isEqualTo("STORE_DUPLICATE");
        ApiClient.Response renameClash = owner.patchJson(BASE + "/" + other, "{\"name\":\"sucursal centro\"}");
        assertThat(renameClash.status()).isEqualTo(409);
        assertThat(renameClash.json().get("code").asString()).isEqualTo("STORE_DUPLICATE");

        owner.postJson(BASE + "/" + first + "/archive", null);
        assertThat(owner.postJson(BASE, store("Sucursal Centro")).status()).isEqualTo(201);
        assertThat(create(loggedIn(data.createBookstore().owner().email()), "Sucursal Sur"))
                .as("otra libreria puede usar el mismo nombre").isNotBlank();
    }

    @Test
    void staffOnlyReadsAndInstitutionsAreForbidden() {
        TestData.Bookstore store = data.createBookstore();
        String id = create(loggedIn(store.owner().email()), "Sucursal Centro");
        ApiClient staff = loggedIn(store.staff().email());

        assertThat(staff.get(BASE).json()).hasSize(1);
        assertThat(staff.get(BASE + "/" + id).status()).isEqualTo(200);
        assertThat(staff.postJson(BASE, store("Nueva")).status()).isEqualTo(403);
        assertThat(staff.patchJson(BASE + "/" + id, "{\"city\":\"X\"}").status()).isEqualTo(403);
        assertThat(staff.postJson(BASE + "/" + id + "/archive", null).status()).isEqualTo(403);

        ApiClient institution = loggedIn(data.createInstitution("VERIFIED").admin().email());
        assertThat(institution.get(BASE).status()).isEqualTo(403);
        assertThat(institution.postJson(BASE, store("Escuela")).status()).isEqualTo(403);
        assertThat(client().get(BASE).status()).isEqualTo(401);

        assertThat(admin.queryForObject("SELECT count(*) FROM store WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
        assertThat(admin.queryForObject("SELECT city FROM store WHERE id = ?::uuid", String.class, id)).isEqualTo("Ciudad Ejemplo");
    }

    @Test
    void anotherBookstoreGetsUniform404AndChangesNothing() {
        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        String id = create(loggedIn(a.owner().email()), "Sucursal Centro");
        ApiClient ownerB = loggedIn(b.owner().email());

        assertThat(ownerB.get(BASE + "/" + id).status()).isEqualTo(404);
        assertThat(ownerB.patchJson(BASE + "/" + id, "{\"city\":\"Hackeada\"}").status()).isEqualTo(404);
        assertThat(ownerB.postJson(BASE + "/" + id + "/archive", null).status()).isEqualTo(404);
        assertThat(ownerB.get(BASE).json()).isEmpty();
        assertThat(ownerB.get(BASE + "?bookstoreId=" + a.tenantId()).status()).isEqualTo(400);
        assertThat(ownerB.postJson(BASE, "{\"name\":\"X\",\"addressLine\":\"Y\",\"city\":\"Z\",\"province\":\"JUJUY\","
                + "\"tenantId\":\"" + a.tenantId() + "\"}").status()).isEqualTo(400);

        assertThat(admin.queryForObject("SELECT city || ':' || status FROM store WHERE id = ?::uuid", String.class, id))
                .isEqualTo("Ciudad Ejemplo:ACTIVE");
        assertThat(admin.queryForObject("SELECT count(*) FROM store WHERE tenant_id = ?", Integer.class, b.tenantId())).isZero();
    }

    @Test
    void validationRejectsBadInputWithoutChanges() {
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        String id = create(owner, "Sucursal Centro");

        for (String body : List.of(
                "{\"name\":\"\",\"addressLine\":\"A\",\"city\":\"B\",\"province\":\"JUJUY\"}",
                "{\"name\":\"N\",\"addressLine\":\"A\",\"city\":\"B\"}",
                "{\"name\":\"N\",\"addressLine\":\"A\",\"city\":\"B\",\"province\":\"ATLANTIDA\"}",
                "{\"name\":\"" + "n".repeat(101) + "\",\"addressLine\":\"A\",\"city\":\"B\",\"province\":\"JUJUY\"}",
                "{\"name\":\"N\\u0000\",\"addressLine\":\"A\",\"city\":\"B\",\"province\":\"JUJUY\"}",
                "{\"name\":\"N\",\"addressLine\":\"A\",\"city\":\"B\",\"province\":\"JUJUY\",\"pickupNotes\":\""
                        + "x".repeat(501) + "\"}")) {
            assertThat(owner.postJson(BASE, body).status()).as(body.length() > 120 ? "texto largo" : body).isEqualTo(400);
        }
        assertThat(owner.patchJson(BASE + "/" + id, "{}").status()).isEqualTo(400);
        assertThat(owner.patchJson(BASE + "/" + id, "{\"name\":\"   \"}").status()).isEqualTo(400);
        assertThat(owner.patchJson(BASE + "/" + id, "{\"status\":\"ARCHIVED\"}").status()).isEqualTo(400);
        assertThat(admin.queryForObject("SELECT count(*) FROM store WHERE tenant_id = ?", Integer.class, store.tenantId()))
                .isEqualTo(1);
    }

    @Test
    void databaseRejectsStoresForInstitutionsAndIsolatesTenants() throws Exception {
        TestData.Institution institution = data.createInstitution("VERIFIED");
        assertThatThrownBy(() -> admin.update("INSERT INTO store (tenant_id, name, address_line, city, province, data_origin) "
                + "VALUES (?, 'X', 'Y', 'Z', 'JUJUY', 'synthetic')", institution.tenantId())).as("institucion sin sucursales");
        assertThatThrownBy(() -> admin.update("INSERT INTO store (tenant_id, tenant_kind, name, address_line, city, province, "
                + "data_origin) VALUES (?, 'INSTITUTION', 'X', 'Y', 'Z', 'JUJUY', 'synthetic')", institution.tenantId()));

        TestData.Bookstore a = data.createBookstore();
        TestData.Bookstore b = data.createBookstore();
        String id = create(loggedIn(a.owner().email()), "Sucursal Centro");
        try (Connection c = DbConnections.app()) {
            assertThat(count(c, "SELECT count(*) FROM store")).as("sin contexto no ve nada").isZero();
            DbConnections.bindSession(c, b.tenantId(), b.owner().id());
            assertThat(count(c, "SELECT count(*) FROM store WHERE id = ?::uuid", id)).isZero();
            assertThat(DbConnections.update(c, "UPDATE store SET city = 'x' WHERE id = ?::uuid", id)).isZero();
            assertThatThrownBy(() -> DbConnections.update(c, "INSERT INTO store (tenant_id, name, address_line, city, "
                    + "province, data_origin) VALUES (?, 'X', 'Y', 'Z', 'JUJUY', 'synthetic')", a.tenantId()))
                    .isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> DbConnections.update(c, "DELETE FROM store")).isInstanceOf(SQLException.class);
        }
    }
}
