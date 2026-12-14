package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import com.kitlisto.testsupport.TestData;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Listas escolares desde la institucion: estructura academica, borrador, publicacion, versionado y archivado. */
class SchoolListLifecycleIT extends AbstractApiIT {

    private static final String ME = "/api/v1/institutions/me";
    private static final String LISTS = ME + "/lists";

    private static String item(String category, String description, int quantity, boolean mandatory) {
        return "{\"category\":\"" + category + "\",\"description\":\"" + description + "\",\"quantity\":" + quantity
                + ",\"mandatory\":" + mandatory + ",\"notes\":\"Nota ficticia\"}";
    }

    private static String items(int revision, String... items) {
        return "{\"revision\":" + revision + ",\"items\":[" + String.join(",", items) + "]}";
    }

    private record Setup(TestData.Institution institution, ApiClient admin, String yearId, String gradeId) {
    }

    private Setup verifiedInstitutionWithStructure() {
        return institutionWithStructure("VERIFIED");
    }

    private Setup institutionWithStructure(String status) {
        TestData.Institution institution = data.createInstitution(status);
        ApiClient api = loggedIn(institution.admin().email());
        ApiClient.Response year = api.postJson(ME + "/academic-years", "{\"year\":2027}");
        assertThat(year.status()).isEqualTo(201);
        ApiClient.Response grade = api.postJson(ME + "/grades", "{\"level\":\"PRIMARIO\",\"name\":\"1.er grado\",\"sortOrder\":1}");
        assertThat(grade.status()).isEqualTo(201);
        return new Setup(institution, api, year.json().get("id").asString(), grade.json().get("id").asString());
    }

    private String createList(Setup s, String division) {
        String body = "{\"academicYearId\":\"" + s.yearId() + "\",\"gradeId\":\"" + s.gradeId() + "\""
                + (division == null ? "" : ",\"division\":\"" + division + "\"") + "}";
        ApiClient.Response created = s.admin().postJson(LISTS, body);
        assertThat(created.status()).as(created.body()).isEqualTo(201);
        return created.json().get("list").get("id").asString();
    }

    private int auditCount(UUID tenantId, String action) {
        return admin.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = ?", Integer.class,
                tenantId, action);
    }

    @Test
    void fullLifecycleDraftPublishNewVersionAndSupersede() {
        Setup s = verifiedInstitutionWithStructure();
        ApiClient api = s.admin();

        ApiClient.Response created = api.postJson(LISTS,
                "{\"academicYearId\":\"" + s.yearId() + "\",\"gradeId\":\"" + s.gradeId() + "\",\"division\":\"A\"}");
        assertThat(created.status()).isEqualTo(201);
        String listId = created.json().get("list").get("id").asString();
        assertThat(created.header("Location")).hasValueSatisfying(v -> assertThat(v).endsWith(LISTS + "/" + listId));
        assertThat(created.json().get("list").get("year").asInt()).isEqualTo(2027);
        assertThat(created.json().get("list").get("gradeName").asString()).isEqualTo("1.er grado");
        assertThat(created.json().get("list").get("division").asString()).isEqualTo("A");
        assertThat(created.json().get("draft").get("number").asInt()).isEqualTo(1);
        assertThat(created.json().get("draft").get("revision").asInt()).isZero();
        assertThat(created.json().get("draft").get("items")).isEmpty();
        assertThat(created.json().get("published").isNull()).isTrue();
        assertThat(created.body()).doesNotContain("tenant");

        ApiClient.Response saved = api.putJson(LISTS + "/" + listId + "/draft/items", items(0,
                item("CUADERNOS", "Cuaderno tapa dura 48 hojas", 2, true),
                item("ESCRITURA", "Lápiz negro HB", 3, false)));
        assertThat(saved.status()).as(saved.body()).isEqualTo(200);
        assertThat(saved.json().get("revision").asInt()).isEqualTo(1);
        assertThat(saved.json().get("items")).hasSize(2);
        assertThat(saved.json().get("items").get(0).get("position").asInt()).isEqualTo(1);
        assertThat(saved.json().get("items").get(1).get("description").asString()).isEqualTo("Lápiz negro HB");

        ApiClient.Response published = api.postJson(LISTS + "/" + listId + "/publish", "{\"revision\":1}");
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertThat(published.json().get("published").get("number").asInt()).isEqualTo(1);
        assertThat(published.json().get("published").get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(published.json().get("published").get("publishedAt").isNull()).isFalse();
        assertThat(published.json().get("draft").isNull()).isTrue();
        assertThat(published.json().get("list").get("publishedVersion").asInt()).isEqualTo(1);

        ApiClient.Response v2 = api.postJson(LISTS + "/" + listId + "/new-version", null);
        assertThat(v2.status()).as(v2.body()).isEqualTo(200);
        assertThat(v2.json().get("draft").get("number").asInt()).isEqualTo(2);
        assertThat(v2.json().get("draft").get("items")).as("copia los articulos de la vigente").hasSize(2);
        assertThat(v2.json().get("published").get("number").asInt()).isEqualTo(1);

        assertThat(api.putJson(LISTS + "/" + listId + "/draft/items",
                items(0, item("ARTE", "Témperas x6", 1, true))).status()).isEqualTo(200);
        ApiClient.Response republished = api.postJson(LISTS + "/" + listId + "/publish", "{\"revision\":1}");
        assertThat(republished.status()).as(republished.body()).isEqualTo(200);
        assertThat(republished.json().get("published").get("number").asInt()).isEqualTo(2);
        assertThat(republished.json().get("published").get("items")).hasSize(1);
        JsonNode versions = republished.json().get("versions");
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(versions.get(1).get("status").asString()).isEqualTo("SUPERSEDED");

        ApiClient.Response v1 = api.get(LISTS + "/" + listId + "/versions/1");
        assertThat(v1.status()).isEqualTo(200);
        assertThat(v1.json().get("status").asString()).isEqualTo("SUPERSEDED");
        assertThat(v1.json().get("items")).as("la version reemplazada conserva su contenido").hasSize(2);
        assertThat(v1.json().get("items").get(0).get("description").asString()).isEqualTo("Cuaderno tapa dura 48 hojas");

        UUID tenant = s.institution().tenantId();
        assertThat(auditCount(tenant, "SCHOOL_LIST_CREATED")).isEqualTo(1);
        assertThat(auditCount(tenant, "SCHOOL_LIST_DRAFT_UPDATED")).isEqualTo(2);
        assertThat(auditCount(tenant, "SCHOOL_LIST_PUBLISHED")).isEqualTo(2);
        assertThat(auditCount(tenant, "SCHOOL_LIST_VERSION_CREATED")).isEqualTo(1);
        List<String> metadata = admin.queryForList("SELECT metadata::text FROM audit_log WHERE tenant_id = ?",
                String.class, tenant);
        assertThat(String.join(" ", metadata)).as("la auditoria no guarda textos de articulos")
                .doesNotContain("Cuaderno", "Lápiz", "Témperas", "Nota ficticia");
        assertThat(admin.queryForObject("SELECT metadata->>'superseded_version' FROM audit_log WHERE tenant_id = ? "
                + "AND action = 'SCHOOL_LIST_PUBLISHED' ORDER BY created_at DESC LIMIT 1", String.class, tenant)).isEqualTo("1");
    }

    @Test
    void unverifiedInstitutionCannotPublishAndNothingChanges() {
        Setup s = institutionWithStructure("PENDING");
        String listId = createList(s, null);
        assertThat(s.admin().putJson(LISTS + "/" + listId + "/draft/items",
                items(0, item("LIBROS", "Libro ficticio", 1, true))).status()).isEqualTo(200);

        ApiClient.Response publish = s.admin().postJson(LISTS + "/" + listId + "/publish", "{\"revision\":1}");

        assertThat(publish.status()).isEqualTo(409);
        assertThat(publish.json().get("code").asString()).isEqualTo("INSTITUTION_NOT_VERIFIED");
        assertThat(admin.queryForObject("SELECT status FROM school_list_version WHERE list_id = ?::uuid", String.class, listId))
                .isEqualTo("DRAFT");
        assertThat(auditCount(s.institution().tenantId(), "SCHOOL_LIST_PUBLISHED")).isZero();
        assertThat(s.admin().get("/api/v1/auth/me").json().get("tenant").get("status").asString()).isEqualTo("PENDING");
        assertThat(s.admin().get("/api/v1/auth/me").json().get("tenant").get("kind").asString()).isEqualTo("INSTITUTION");
    }

    @Test
    void emptyDraftCannotBePublished() {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);

        ApiClient.Response publish = s.admin().postJson(LISTS + "/" + listId + "/publish", "{\"revision\":0}");

        assertThat(publish.status()).isEqualTo(409);
        assertThat(publish.json().get("code").asString()).isEqualTo("DRAFT_EMPTY");
    }

    @Test
    void staleRevisionIsRejectedOnSaveAndPublishWithoutChanges() {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);
        assertThat(s.admin().putJson(LISTS + "/" + listId + "/draft/items",
                items(0, item("OTROS", "Original", 1, true))).status()).isEqualTo(200);

        ApiClient.Response staleSave = s.admin().putJson(LISTS + "/" + listId + "/draft/items",
                items(0, item("OTROS", "Pisado", 1, true)));
        ApiClient.Response stalePublish = s.admin().postJson(LISTS + "/" + listId + "/publish", "{\"revision\":0}");

        assertThat(staleSave.status()).isEqualTo(409);
        assertThat(staleSave.json().get("code").asString()).isEqualTo("REVISION_CONFLICT");
        assertThat(stalePublish.status()).isEqualTo(409);
        assertThat(stalePublish.json().get("code").asString()).isEqualTo("REVISION_CONFLICT");
        JsonNode draft = s.admin().get(LISTS + "/" + listId).json().get("draft");
        assertThat(draft.get("revision").asInt()).isEqualTo(1);
        assertThat(draft.get("items").get(0).get("description").asString()).isEqualTo("Original");
    }

    @Test
    void listIdentityIsUniqueIgnoringCaseAndArchivingFreesIt() {
        Setup s = verifiedInstitutionWithStructure();
        String first = createList(s, "Turno Tarde");
        String body = "{\"academicYearId\":\"" + s.yearId() + "\",\"gradeId\":\"" + s.gradeId() + "\",\"division\":\"turno tarde\"}";

        ApiClient.Response duplicate = s.admin().postJson(LISTS, body);
        assertThat(duplicate.status()).isEqualTo(409);
        assertThat(duplicate.json().get("code").asString()).isEqualTo("LIST_DUPLICATE");
        assertThat(createList(s, "B")).as("otra division es otra lista").isNotEqualTo(first);
        assertThat(createList(s, null)).as("sin division tambien es otra lista").isNotEqualTo(first);

        assertThat(s.admin().postJson(LISTS + "/" + first + "/archive", null).status()).isEqualTo(204);
        assertThat(s.admin().postJson(LISTS + "/" + first + "/archive", null).status()).as("idempotente").isEqualTo(204);
        assertThat(s.admin().postJson(LISTS, body).status()).as("archivada libera la identidad").isEqualTo(201);
        assertThat(auditCount(s.institution().tenantId(), "SCHOOL_LIST_ARCHIVED")).isEqualTo(1);
    }

    @Test
    void archivedListCannotBeEditedPublishedOrVersioned() {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);
        s.admin().postJson(LISTS + "/" + listId + "/archive", null);

        for (ApiClient.Response response : List.of(
                s.admin().putJson(LISTS + "/" + listId + "/draft/items", items(0, item("OTROS", "X", 1, true))),
                s.admin().postJson(LISTS + "/" + listId + "/publish", "{\"revision\":0}"),
                s.admin().postJson(LISTS + "/" + listId + "/new-version", null))) {
            assertThat(response.status()).isEqualTo(409);
            assertThat(response.json().get("code").asString()).isEqualTo("LIST_NOT_ACTIVE");
        }
        assertThat(s.admin().get(LISTS).json().get("totalElements").asInt()).as("por defecto sin archivadas").isZero();
        assertThat(s.admin().get(LISTS + "?includeArchived=true").json().get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void newVersionRequiresNoDraftAndAPublishedVersion() {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);

        ApiClient.Response withDraft = s.admin().postJson(LISTS + "/" + listId + "/new-version", null);

        assertThat(withDraft.status()).isEqualTo(409);
        assertThat(withDraft.json().get("code").asString()).isEqualTo("DRAFT_EXISTS");
    }

    @Test
    void itemValidationRejectsBadInputWithoutChanges() {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);
        String path = LISTS + "/" + listId + "/draft/items";
        String tooMany = items(0, IntStream.range(0, 201).mapToObj(i -> item("OTROS", "Art " + i, 1, true))
                .toArray(String[]::new));

        for (String body : List.of(
                items(0, item("OTROS", "Cantidad cero", 0, true)),
                items(0, item("OTROS", "Cantidad excesiva", 1000, true)),
                items(0, item("INVENTADA", "Categoria inexistente", 1, true)),
                items(0, item("OTROS", "", 1, true)),
                items(0, item("OTROS", "x".repeat(301), 1, true)),
                items(0, "{\"category\":\"OTROS\",\"description\":\"Sin obligatoriedad\",\"quantity\":1}"),
                items(0, "{\"category\":\"OTROS\",\"description\":\"Con tenant\",\"quantity\":1,\"mandatory\":true,\"tenantId\":\"x\"}"),
                items(0, item("OTROS", "Control\\u0000", 1, true)),
                "{\"items\":[]}",
                tooMany)) {
            assertThat(s.admin().putJson(path, body).status()).as(body.length() > 200 ? "201 items" : body).isEqualTo(400);
        }
        assertThat(admin.queryForObject("SELECT revision FROM school_list_version WHERE list_id = ?::uuid", Integer.class,
                listId)).isZero();
    }

    @Test
    void concurrentPublishAndNewVersionYieldOneWinnerAndNever500() throws Exception {
        Setup s = verifiedInstitutionWithStructure();
        String listId = createList(s, null);
        assertThat(s.admin().putJson(LISTS + "/" + listId + "/draft/items",
                items(0, item("OTROS", "Artículo", 1, true))).status()).isEqualTo(200);
        int threads = 6;
        List<ApiClient> clients = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            clients.add(loggedIn(s.institution().admin().email()));
        }

        List<Integer> publishes = race(clients, c -> c.postJson(LISTS + "/" + listId + "/publish", "{\"revision\":1}").status());
        assertThat(publishes.stream().filter(st -> st == 200).count()).as("estados %s", publishes).isEqualTo(1);
        assertThat(publishes.stream().filter(st -> st == 409).count()).as("estados %s", publishes).isEqualTo(threads - 1);

        List<Integer> versions = race(clients, c -> c.postJson(LISTS + "/" + listId + "/new-version", null).status());
        assertThat(versions.stream().filter(st -> st == 200).count()).as("estados %s", versions).isEqualTo(1);
        assertThat(versions.stream().filter(st -> st == 409).count()).as("estados %s", versions).isEqualTo(threads - 1);

        assertThat(admin.queryForList("SELECT status FROM school_list_version WHERE list_id = ?::uuid ORDER BY version_number",
                String.class, listId)).containsExactly("PUBLISHED", "DRAFT");
        assertThat(auditCount(s.institution().tenantId(), "SCHOOL_LIST_PUBLISHED")).isEqualTo(1);
    }

    private static List<Integer> race(List<ApiClient> clients, Function<ApiClient, Integer> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(clients.size());
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (ApiClient client : clients) {
            futures.add(pool.submit(() -> {
                go.await();
                return call.apply(client);
            }));
        }
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        return statuses;
    }

    @Test
    void academicStructureRejectsDuplicatesAndAllowsRenaming() {
        Setup s = verifiedInstitutionWithStructure();
        ApiClient api = s.admin();

        ApiClient.Response dupYear = api.postJson(ME + "/academic-years", "{\"year\":2027}");
        assertThat(dupYear.status()).isEqualTo(409);
        assertThat(dupYear.json().get("code").asString()).isEqualTo("ACADEMIC_YEAR_DUPLICATE");
        assertThat(api.postJson(ME + "/academic-years", "{\"year\":1999}").status()).isEqualTo(400);

        ApiClient.Response dupGrade = api.postJson(ME + "/grades", "{\"level\":\"PRIMARIO\",\"name\":\"1.ER GRADO\"}");
        assertThat(dupGrade.status()).isEqualTo(409);
        assertThat(dupGrade.json().get("code").asString()).isEqualTo("GRADE_DUPLICATE");
        assertThat(api.postJson(ME + "/grades", "{\"level\":\"INICIAL\",\"name\":\"1.er grado\"}").status())
                .as("mismo nombre en otro nivel").isEqualTo(201);
        assertThat(api.postJson(ME + "/grades", "{\"level\":\"SECUNDARIO\",\"name\":\"1.er año\"}").status()).isEqualTo(400);

        ApiClient.Response renamed = api.patchJson(ME + "/grades/" + s.gradeId(), "{\"name\":\"Primer grado\",\"sortOrder\":2}");
        assertThat(renamed.status()).isEqualTo(200);
        assertThat(renamed.json().get("name").asString()).isEqualTo("Primer grado");
        assertThat(renamed.json().get("level").asString()).isEqualTo("PRIMARIO");
        assertThat(api.patchJson(ME + "/grades/" + s.gradeId(), "{}").status()).isEqualTo(400);

        JsonNode grades = api.get(ME + "/grades").json();
        assertThat(grades).hasSize(2);
        assertThat(grades.get(0).get("level").asString()).as("Inicial primero").isEqualTo("INICIAL");
        assertThat(api.get(ME + "/academic-years").json().get(0).get("year").asInt()).isEqualTo(2027);
        assertThat(auditCount(s.institution().tenantId(), "GRADE_UPDATED")).isEqualTo(1);
    }
}
