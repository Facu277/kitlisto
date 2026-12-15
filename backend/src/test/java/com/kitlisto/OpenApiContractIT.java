package com.kitlisto;

import com.kitlisto.testsupport.AbstractApiIT;
import com.kitlisto.testsupport.ApiClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Contrato OpenAPI (6d): el documento que genera la aplicacion coincide con docs/api/openapi.json, versionado en el
 * repo. Si un cambio de API es intencional, regenerar con {@code KITLISTO_OPENAPI_UPDATE=1 ./mvnw verify
 * -Dit.test=OpenApiContractIT} y revisar el diff. Ademas verifica reglas del contrato que no dependen de la copia.
 */
@TestPropertySource(properties = "springdoc.api-docs.enabled=true")
class OpenApiContractIT extends AbstractApiIT {

    private static final Path SNAPSHOT = Path.of(System.getProperty("user.dir")).resolve("../docs/api/openapi.json")
            .normalize();
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();
    private static final Set<String> METHODS = Set.of("get", "post", "put", "patch", "delete");
    /**
     * Operaciones sin sesion, a proposito (SecurityConfiguration): portal publico, login/CSRF, comprador invitado
     * con enlace privado y activacion por invitacion. Cualquier otra debe rechazar al anonimo.
     */
    private static final List<Pattern> PUBLIC = List.of(
            Pattern.compile("GET /api/v1/marketplace/.*"),
            Pattern.compile("GET /api/v1/auth/csrf"),
            Pattern.compile("POST /api/v1/auth/login"),
            Pattern.compile("(GET|POST) /api/v1/orders(/current.*|/link-resend)?"),
            Pattern.compile("(GET|POST) /api/v1/conversations(/current.*|/link-resend)?"),
            Pattern.compile("(GET|POST) /api/v1/account/invitations/current(/accept)?"));

    private JsonNode generated() {
        ApiClient.Response r = client().get("/v3/api-docs");
        assertThat(r.status()).as(r.body()).isEqualTo(200);
        ObjectNode doc = (ObjectNode) JSON.readTree(r.body());
        doc.remove("servers"); // URL con el puerto aleatorio de la prueba
        return doc;
    }

    private static String canonical(JsonNode doc) {
        // Reordena claves para que la comparacion no dependa del orden de generacion.
        Object tree = JSON.convertValue(doc, Object.class);
        return JSON.writeValueAsString(tree).replace("\r\n", "\n") + "\n";
    }

    @Test
    void theGeneratedContractMatchesTheVersionedCopy() throws IOException {
        String current = canonical(generated());
        if ("1".equals(System.getenv("KITLISTO_OPENAPI_UPDATE"))) {
            Files.createDirectories(SNAPSHOT.getParent());
            Files.writeString(SNAPSHOT, current, StandardCharsets.UTF_8);
        }
        assertThat(SNAPSHOT).as("falta docs/api/openapi.json: generarlo con KITLISTO_OPENAPI_UPDATE=1").exists();
        String versioned = Files.readString(SNAPSHOT, StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertThat(current)
                .as("la API cambio: si es intencional, regenerar docs/api/openapi.json (ver javadoc) y revisar el diff")
                .isEqualTo(versioned);
    }

    @Test
    void everyOperationIsUnderApiV1WithASummaryAndNeverTakesATenantFromTheClient() {
        JsonNode paths = generated().get("paths");
        List<String> problems = new ArrayList<>();
        for (var path : paths.properties()) {
            if (!path.getKey().startsWith("/api/v1/")) {
                problems.add(path.getKey() + ": fuera de /api/v1");
            }
            for (var op : path.getValue().properties()) {
                if (!METHODS.contains(op.getKey())) {
                    continue;
                }
                String id = op.getKey().toUpperCase() + " " + path.getKey();
                JsonNode summary = op.getValue().get("summary");
                if (summary == null || summary.asString().isBlank()) {
                    problems.add(id + ": sin summary");
                }
                JsonNode params = op.getValue().get("parameters");
                if (params != null) {
                    params.forEach(p -> {
                        if (p.get("name").asString().toLowerCase().contains("tenant")) {
                            problems.add(id + ": recibe el tenant del cliente");
                        }
                    });
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void everyNonPublicOperationRejectsAnAnonymousCaller() {
        JsonNode paths = generated().get("paths");
        ApiClient anonymous = client();
        anonymous.fetchCsrf(); // con CSRF valido: lo que se prueba es la autorizacion, no el token
        List<String> problems = new ArrayList<>();
        int checked = 0;
        for (var path : paths.properties()) {
            String concrete = path.getKey().replaceAll("\\{[^}]+}", UUID.randomUUID().toString());
            for (var op : path.getValue().properties()) {
                if (!METHODS.contains(op.getKey())) {
                    continue;
                }
                String id = op.getKey().toUpperCase() + " " + path.getKey();
                if (PUBLIC.stream().anyMatch(p -> p.matcher(id).matches())) {
                    continue;
                }
                boolean write = !"get".equals(op.getKey());
                ApiClient.Response r = anonymous.send(op.getKey().toUpperCase(), concrete, write ? "{}" : null, write);
                checked++;
                if (r.status() != 401 && r.status() != 403) {
                    problems.add(id + " -> " + r.status());
                }
            }
        }
        assertThat(checked).as("operaciones protegidas revisadas").isGreaterThanOrEqualTo(80);
        assertThat(problems).as("operaciones protegidas que no rechazan al anonimo").isEmpty();
    }
}
