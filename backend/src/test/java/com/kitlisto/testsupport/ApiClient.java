package com.kitlisto.testsupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Cliente HTTP real para pruebas: conserva cookies a mano (para poder inspeccionar los Set-Cookie), agrega
 * X-XSRF-TOKEN desde la cookie XSRF-TOKEN en las escrituras y no sigue redirecciones.
 */
public final class ApiClient {

    public record Response(int status, Map<String, List<String>> headers, String body) {

        public Optional<String> header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .flatMap(e -> e.getValue().stream()).findFirst();
        }

        public List<String> all(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .flatMap(e -> e.getValue().stream()).toList();
        }

        public JsonNode json() {
            return MAPPER.readTree(body);
        }
    }

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final String baseUrl;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    /** Cookies recibidas en la ultima respuesta, sin interpretar (para validar atributos). */
    private List<String> lastSetCookies = List.of();

    public ApiClient(int port) {
        this.baseUrl = "http://127.0.0.1:" + port;
    }

    public String cookie(String name) {
        return cookies.get(name);
    }

    public void setCookie(String name, String value) {
        cookies.put(name, value);
    }

    public void clearCookies() {
        cookies.clear();
    }

    public List<String> lastSetCookies() {
        return lastSetCookies;
    }

    public Response get(String path, String... headers) {
        return send("GET", path, null, false, headers);
    }

    /** GET /api/v1/auth/csrf: deja la cookie XSRF-TOKEN y devuelve el token del cuerpo. */
    public String fetchCsrf() {
        Response r = get("/api/v1/auth/csrf");
        return r.json().get("token").asString();
    }

    public Response postJson(String path, String json, String... headers) {
        return send("POST", path, json, true, headers);
    }

    public Response putJson(String path, String json, String... headers) {
        return send("PUT", path, json, true, headers);
    }

    public Response patchJson(String path, String json, String... headers) {
        return send("PATCH", path, json, true, headers);
    }

    public Response delete(String path, String... headers) {
        return send("DELETE", path, null, true, headers);
    }

    /** POST sin cabecera CSRF. */
    public Response postJsonWithoutCsrf(String path, String json, String... headers) {
        return send("POST", path, json, false, headers);
    }

    public Response postRaw(String path, String contentType, String body, String... headers) {
        HttpRequest.Builder builder = base(path).header("Content-Type", contentType);
        addCsrf(builder);
        addHeaders(builder, headers);
        return exec(builder.method("POST", HttpRequest.BodyPublishers.ofString(body)).build());
    }

    public Response postBytes(String path, String contentType, byte[] body, boolean csrf, String... headers) {
        HttpRequest.Builder builder = base(path).header("Content-Type", contentType);
        if (csrf) {
            addCsrf(builder);
        }
        addHeaders(builder, headers);
        return exec(builder.method("POST", HttpRequest.BodyPublishers.ofByteArray(body)).build());
    }

    public Response send(String method, String path, String json, boolean csrf, String... headers) {
        HttpRequest.Builder builder = base(path);
        if (json != null) {
            builder.header("Content-Type", "application/json");
        }
        if (csrf) {
            addCsrf(builder);
        }
        addHeaders(builder, headers);
        builder.method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        return exec(builder.build());
    }

    /** Login completo: csrf + POST /login. */
    public Response login(String email, String password) {
        fetchCsrf();
        return postJson("/api/v1/auth/login",
                "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private HttpRequest.Builder base(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path));
        if (!cookies.isEmpty()) {
            StringBuilder header = new StringBuilder();
            cookies.forEach((k, v) -> header.append(header.isEmpty() ? "" : "; ").append(k).append('=').append(v));
            builder.header("Cookie", header.toString());
        }
        return builder;
    }

    private void addCsrf(HttpRequest.Builder builder) {
        String xsrf = cookies.containsKey("__Host-XSRF-TOKEN") ? cookies.get("__Host-XSRF-TOKEN") : cookies.get("XSRF-TOKEN");
        if (xsrf != null) {
            builder.header("X-XSRF-TOKEN", xsrf);
        }
    }

    private static void addHeaders(HttpRequest.Builder builder, String... headers) {
        for (int i = 0; i + 1 < headers.length; i += 2) {
            builder.header(headers[i], headers[i + 1]);
        }
    }

    private Response exec(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            lastSetCookies = response.headers().allValues("Set-Cookie");
            for (String setCookie : lastSetCookies) {
                String pair = setCookie.split(";", 2)[0];
                int eq = pair.indexOf('=');
                String name = pair.substring(0, eq);
                String value = pair.substring(eq + 1);
                boolean expired = setCookie.toLowerCase().contains("max-age=0") || value.isEmpty();
                if (expired) {
                    cookies.remove(name);
                } else {
                    cookies.put(name, value);
                }
            }
            return new Response(response.statusCode(), response.headers().map(), response.body());
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }
}
