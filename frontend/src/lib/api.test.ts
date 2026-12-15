import { describe, expect, it } from "vitest";
import { CSRF, SYNTHETIC_ME, installFakeFetch, json, noContent, problem } from "@/test/fake-fetch";
import { ApiError, SESSION_EXPIRED_EVENT, apiRequest } from "./api";
import { getMe, login, logout } from "./session";

describe("apiRequest", () => {
  it("GET usa el mismo origen, envía la cookie de sesión y no pide token CSRF", async () => {
    const { calls } = installFakeFetch({ "GET /api/v1/auth/me": json(200, SYNTHETIC_ME) });

    await expect(getMe()).resolves.toEqual(SYNTHETIC_ME);

    expect(calls).toHaveLength(1);
    expect(calls[0]?.url).toBe("/api/v1/auth/me");
    expect(calls[0]?.init.credentials).toBe("same-origin");
    expect(calls[0]?.init.cache).toBe("no-store");
  });

  it("las escrituras piden un token CSRF nuevo y lo envían en la cabecera indicada por el backend", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": json(200, SYNTHETIC_ME),
    });

    await login("propietario@libreria-norte.example.test", "contrasena-sintetica");

    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual(["GET /api/v1/auth/csrf", "POST /api/v1/auth/login"]);
    const headers = calls[1]?.init.headers as Record<string, string>;
    expect(headers["X-XSRF-TOKEN"]).toBe(CSRF.token);
    expect(headers["Content-Type"]).toBe("application/json");
  });

  it("el cuerpo del login solo contiene email y contraseña (sin tenant ni rol)", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": json(200, SYNTHETIC_ME),
    });

    await login("propietario@libreria-norte.example.test", "contrasena-sintetica");

    const body = JSON.parse(calls[1]?.init.body as string) as Record<string, unknown>;
    expect(Object.keys(body).sort()).toEqual(["email", "password"]);
  });

  it("usa el nombre de cabecera CSRF que devuelve el backend (p. ej. en demo)", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, { headerName: "X-OTRA-CABECERA", token: "t" }),
      "POST /api/v1/auth/logout": noContent(),
    });

    await expect(logout()).resolves.toBeUndefined();

    expect((calls[1]?.init.headers as Record<string, string>)["X-OTRA-CABECERA"]).toBe("t");
  });

  it("convierte Problem Details en ApiError con el código estable", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": problem(401, "AUTH_INVALID_CREDENTIALS"),
    });

    const error = await login("x@example.test", "y").catch((e: unknown) => e);

    expect(error).toBeInstanceOf(ApiError);
    expect((error as ApiError).status).toBe(401);
    expect((error as ApiError).code).toBe("AUTH_INVALID_CREDENTIALS");
  });

  it("una respuesta de error sin JSON produce ApiError solo con el estado", async () => {
    installFakeFetch({ "GET /api/v1/auth/me": new Response("<html>", { status: 502 }) });

    const error = (await getMe().catch((e: unknown) => e)) as ApiError;

    expect(error.status).toBe(502);
    expect(error.code).toBeNull();
  });

  it("si falla la obtención del token CSRF no se envía la escritura", async () => {
    const { calls } = installFakeFetch({ "GET /api/v1/auth/csrf": problem(503, "SERVICE_BUSY") });

    await expect(logout()).rejects.toMatchObject({ status: 503 });
    expect(calls).toHaveLength(1);
  });

  it.each(["//evil.example.test/x", "https://evil.example.test", "sin-barra", "/a\\b"])(
    "rechaza rutas que no son relativas a la API: %s",
    async (path) => {
      const { calls } = installFakeFetch({});
      await expect(apiRequest("GET", path)).rejects.toThrow("Ruta de API inválida");
      expect(calls).toHaveLength(0);
    },
  );
});

describe("sesión vencida", () => {
  it("un 401 UNAUTHENTICATED de la API avisa a la ventana para llevar al login", async () => {
    installFakeFetch({ "GET /api/v1/bookstore/offers": problem(401, "UNAUTHENTICATED") });
    let notified = 0;
    const onExpired = () => notified++;
    window.addEventListener(SESSION_EXPIRED_EVENT, onExpired);
    await expect(apiRequest("GET", "/bookstore/offers")).rejects.toBeInstanceOf(ApiError);
    window.removeEventListener(SESSION_EXPIRED_EVENT, onExpired);
    expect(notified).toBe(1);
  });

  it("un 401 del login (credenciales) u otro código no avisa", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      "POST /api/v1/auth/login": problem(401, "UNAUTHENTICATED"),
      "GET /api/v1/bookstore/stores": problem(403, "FORBIDDEN"),
    });
    let notified = 0;
    const onExpired = () => notified++;
    window.addEventListener(SESSION_EXPIRED_EVENT, onExpired);
    await expect(apiRequest("POST", "/auth/login", { email: "a@example.test", password: "x" })).rejects.toThrow();
    await expect(apiRequest("GET", "/bookstore/stores")).rejects.toThrow();
    window.removeEventListener(SESSION_EXPIRED_EVENT, onExpired);
    expect(notified).toBe(0);
  });
});
