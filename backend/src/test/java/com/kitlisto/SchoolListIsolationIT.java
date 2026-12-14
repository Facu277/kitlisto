package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Aislamiento de instituciones y separacion de roles: una institucion no ve ni modifica lo de otra, una libreria no
 * entra al area de instituciones (y viceversa), y las librerias solo ven versiones vigentes de listas activas de
 * instituciones verificadas.
 */
class SchoolListIsolationIT extends AbstractApiIT {

    private static final String ME = "/api/v1/institutions/me";
    private static final String LISTS = ME + "/lists";
    private static final String BOOKSTORE_LISTS = "/api/v1/bookstore/school-lists";

    private record Fixture(TestData.Institution institution, UUID yearId, UUID gradeId, UUID listId, UUID versionId) {
    }

    /** Institucion con ciclo 2027, un grado y una lista (version 1 con un item, publicada o no). */
    private Fixture institution(String status, boolean publish) {
        TestData.Institution institution = data.createInstitution(status);
        UUID year = data.createAcademicYear(institution.tenantId(), 2027);
        UUID grade = data.createGrade(institution.tenantId(), "INICIAL", "Sala de 4");
        UUID[] list = data.createList(institution.tenantId(), year, grade, null, publish);
        return new Fixture(institution, year, grade, list[0], list[1]);
    }

    private String versionStatus(UUID versionId) {
        return admin.queryForObject("SELECT status || ':' || revision FROM school_list_version WHERE id = ?", String.class,
                versionId);
    }

    @Test
    void anotherInstitutionGetsUniform404AndChangesNothing() {
        Fixture a = institution("VERIFIED", false);
        Fixture b = institution("VERIFIED", false);
        ApiClient adminB = loggedIn(b.institution().admin().email());
        String foreign = LISTS + "/" + a.listId();
        String before = versionStatus(a.versionId());

        for (ApiClient.Response response : List.of(
                adminB.get(foreign),
                adminB.get(foreign + "/versions/1"),
                adminB.putJson(foreign + "/draft/items", "{\"revision\":0,\"items\":[]}"),
                adminB.postJson(foreign + "/publish", "{\"revision\":0}"),
                adminB.postJson(foreign + "/new-version", null),
                adminB.postJson(foreign + "/archive", null),
                adminB.patchJson(ME + "/grades/" + a.gradeId(), "{\"name\":\"Cambiado\"}"))) {
            assertThat(response.status()).as(response.body()).isEqualTo(404);
        }
        ApiClient.Response crossReference = adminB.postJson(LISTS,
                "{\"academicYearId\":\"" + a.yearId() + "\",\"gradeId\":\"" + a.gradeId() + "\"}");
        assertThat(crossReference.status()).as("no puede usar ciclo/grado de otra institucion").isEqualTo(404);

        assertThat(versionStatus(a.versionId())).isEqualTo(before);
        assertThat(admin.queryForObject("SELECT status FROM school_list WHERE id = ?", String.class, a.listId()))
                .isEqualTo("ACTIVE");
        assertThat(admin.queryForObject("SELECT name FROM grade WHERE id = ?", String.class, a.gradeId()))
                .isEqualTo("Sala de 4");
        assertThat(adminB.get(LISTS).json().get("items").toString()).doesNotContain(a.listId().toString());
        assertThat(adminB.get(ME + "/grades").json().toString()).doesNotContain(a.gradeId().toString());
    }

    @Test
    void bookstoreRolesCannotUseInstitutionEndpointsAndViceVersa() {
        Fixture a = institution("VERIFIED", true);
        TestData.Bookstore store = data.createBookstore();
        ApiClient owner = loggedIn(store.owner().email());
        ApiClient staff = loggedIn(store.staff().email());
        ApiClient institutionAdmin = loggedIn(a.institution().admin().email());

        for (ApiClient bookstoreUser : List.of(owner, staff)) {
            assertThat(bookstoreUser.get(LISTS).status()).isEqualTo(403);
            assertThat(bookstoreUser.get(ME + "/grades").status()).isEqualTo(403);
            assertThat(bookstoreUser.postJson(ME + "/academic-years", "{\"year\":2030}").status()).isEqualTo(403);
            assertThat(bookstoreUser.postJson(LISTS + "/" + a.listId() + "/archive", null).status()).isEqualTo(403);
        }
        assertThat(institutionAdmin.get(BOOKSTORE_LISTS).status()).isEqualTo(403);
        assertThat(institutionAdmin.get(BOOKSTORE_LISTS + "/" + a.versionId()).status()).isEqualTo(403);
        assertThat(institutionAdmin.get("/api/v1/bookstore/catalog/products").status()).isEqualTo(403);
        assertThat(institutionAdmin.postJson("/api/v1/bookstore/catalog/products",
                "{\"sku\":\"X-1\",\"name\":\"X\",\"price\":1}").status()).isEqualTo(403);

        assertThat(admin.queryForObject("SELECT count(*) FROM academic_year WHERE year = 2030 AND tenant_id = ?",
                Integer.class, store.tenantId())).isZero();
        assertThat(admin.queryForObject("SELECT status FROM school_list WHERE id = ?", String.class, a.listId()))
                .isEqualTo("ACTIVE");
        assertThat(admin.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ?", Integer.class,
                a.institution().tenantId())).isZero();
    }

    @Test
    void anonymousIsUnauthorizedAndInstitutionIdentifiersAreRejected() {
        Fixture a = institution("VERIFIED", true);
        ApiClient anonymous = client();
        assertThat(anonymous.get(LISTS).status()).isEqualTo(401);
        assertThat(anonymous.get(BOOKSTORE_LISTS).status()).isEqualTo(401);

        ApiClient institutionAdmin = loggedIn(a.institution().admin().email());
        String foreignTenant = UUID.randomUUID().toString();
        assertThat(institutionAdmin.get(LISTS + "?institutionId=" + foreignTenant).status()).isEqualTo(400);
        assertThat(institutionAdmin.get(LISTS + "?tenant_id=" + foreignTenant).status()).isEqualTo(400);
        assertThat(institutionAdmin.get(LISTS, "X-Institution-Id", foreignTenant).status()).isEqualTo(400);
        assertThat(institutionAdmin.postJson(LISTS, "{\"academicYearId\":\"" + a.yearId() + "\",\"gradeId\":\""
                + a.gradeId() + "\",\"division\":\"Z\",\"institutionId\":\"" + foreignTenant + "\"}").status()).isEqualTo(400);
        assertThat(admin.queryForObject("SELECT count(*) FROM school_list WHERE division = 'Z'", Integer.class)).isZero();
    }

    @Test
    void bookstoreSeesOnlyCurrentVersionsOfActiveListsOfVerifiedInstitutions() {
        Fixture verified = institution("VERIFIED", true);
        UUID draftOnlyGrade = data.createGrade(verified.institution().tenantId(), "INICIAL", "Sala de 5");
        UUID[] draftOnly = data.createList(verified.institution().tenantId(), verified.yearId(), draftOnlyGrade, null, false);
        UUID archivedGrade = data.createGrade(verified.institution().tenantId(), "PRIMARIO", "2.º grado");
        UUID[] archived = data.createList(verified.institution().tenantId(), verified.yearId(), archivedGrade, null, true);
        admin.update("UPDATE school_list SET status = 'ARCHIVED' WHERE id = ?", archived[0]);
        // Una institucion PENDING no puede publicar por API; se fuerza por SQL para probar el filtro de lectura.
        Fixture pending = institution("PENDING", true);

        TestData.Bookstore store = data.createBookstore();
        ApiClient staff = loggedIn(store.staff().email());

        JsonNode page = staff.get(BOOKSTORE_LISTS + "?institution=" + verified.institution().slug()).json();
        assertThat(page.get("totalElements").asInt()).isEqualTo(1);
        JsonNode summary = page.get("items").get(0);
        assertThat(summary.get("versionId").asString()).isEqualTo(verified.versionId().toString());
        assertThat(summary.get("institutionSlug").asString()).isEqualTo(verified.institution().slug());
        assertThat(summary.get("gradeName").asString()).isEqualTo("Sala de 4");
        assertThat(summary.get("itemCount").asInt()).isEqualTo(1);
        assertThat(page.toString()).doesNotContain("tenant");

        assertThat(staff.get(BOOKSTORE_LISTS + "?institution=" + pending.institution().slug()).json()
                .get("totalElements").asInt()).isZero();
        assertThat(staff.get(BOOKSTORE_LISTS + "?institution=" + verified.institution().slug() + "&year=2026").json()
                .get("totalElements").asInt()).isZero();

        ApiClient.Response detail = staff.get(BOOKSTORE_LISTS + "/" + verified.versionId());
        assertThat(detail.status()).isEqualTo(200);
        assertThat(detail.json().get("current").asBoolean()).isTrue();
        assertThat(detail.json().get("items").get(0).get("description").asString()).isEqualTo("Cuaderno ficticio");

        for (UUID hidden : List.of(draftOnly[1], archived[1], pending.versionId(), UUID.randomUUID())) {
            assertThat(staff.get(BOOKSTORE_LISTS + "/" + hidden).status()).as("version %s", hidden).isEqualTo(404);
        }
        assertThat(staff.get(BOOKSTORE_LISTS + "?institution=NO_VALIDO").status()).isEqualTo(400);
    }

    @Test
    void supersededVersionStaysReadableForBookstoresButIsNotCurrent() {
        Fixture verified = institution("VERIFIED", true);
        ApiClient institutionAdmin = loggedIn(verified.institution().admin().email());
        String list = LISTS + "/" + verified.listId();
        assertThat(institutionAdmin.postJson(list + "/new-version", null).status()).isEqualTo(200);
        assertThat(institutionAdmin.putJson(list + "/draft/items", "{\"revision\":0,\"items\":[{\"category\":\"ARTE\","
                + "\"description\":\"Témperas\",\"quantity\":1,\"mandatory\":true}]}").status()).isEqualTo(200);
        JsonNode published = institutionAdmin.postJson(list + "/publish", "{\"revision\":1}").json();
        String v2 = published.get("published").get("id").asString();

        ApiClient owner = loggedIn(data.createBookstore().owner().email());
        JsonNode old = owner.get(BOOKSTORE_LISTS + "/" + verified.versionId()).json();
        assertThat(old.get("current").asBoolean()).isFalse();
        assertThat(old.get("items").get(0).get("description").asString()).isEqualTo("Cuaderno ficticio");
        JsonNode current = owner.get(BOOKSTORE_LISTS + "?institution=" + verified.institution().slug()).json();
        assertThat(current.get("items")).hasSize(1);
        assertThat(current.get("items").get(0).get("versionId").asString()).isEqualTo(v2);
        assertThat(current.get("items").get(0).get("versionNumber").asInt()).isEqualTo(2);
    }
}
