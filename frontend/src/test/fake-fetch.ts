import { vi } from "vitest";

/** Datos sintéticos (dominio reservado example.test). */
export const SYNTHETIC_ME = {
  userId: "00000000-0000-4000-8000-000000000001",
  email: "propietario@libreria-norte.example.test",
  displayName: "Dueña Ejemplo",
  membershipId: "00000000-0000-4000-8000-000000000002",
  role: "BOOKSTORE_OWNER",
  tenant: {
    id: "00000000-0000-4000-8000-000000000003",
    name: "Librería Ejemplo Norte",
    slug: "libreria-ejemplo-norte",
    kind: "BOOKSTORE",
    status: "VERIFIED",
  },
} as const;

/** Administración de una institución ficticia (verificada salvo que se indique otro estado). */
export function institutionMe(status = "VERIFIED") {
  return {
    userId: "00000000-0000-4000-8000-000000000011",
    email: "admin@escuela-norte.example.test",
    displayName: "Administración Ejemplo",
    membershipId: "00000000-0000-4000-8000-000000000012",
    role: "INSTITUTION_ADMIN" as const,
    tenant: {
      id: "00000000-0000-4000-8000-000000000013",
      name: "Escuela Ejemplo Norte",
      slug: "escuela-ejemplo-norte",
      kind: "INSTITUTION" as const,
      status,
    },
  };
}

export const CSRF = { headerName: "X-XSRF-TOKEN", token: "csrf-token-sintetico" };

export function json(status: number, body: unknown, contentType = "application/json"): Response {
  return new Response(JSON.stringify(body), { status, headers: { "Content-Type": contentType } });
}

export function problem(status: number, code: string): Response {
  return json(status, { type: "about:blank", title: "Error", status, detail: "Detalle", code }, "application/problem+json");
}

export function noContent(): Response {
  return new Response(null, { status: 204 });
}

type Handler = (init: RequestInit) => Response | Promise<Response>;

/**
 * Instala un fetch falso que responde según "MÉTODO /ruta" (ruta completa con query) y registra cada llamada.
 * Una ruta no prevista falla la prueba: ninguna solicitud sale de lo esperado.
 */
export function installFakeFetch(routes: Record<string, Handler | Response>) {
  const calls: { method: string; url: string; init: RequestInit }[] = [];
  const fetchMock = vi.fn(async (input: RequestInfo | URL, init: RequestInit = {}) => {
    const url = typeof input === "string" ? input : input instanceof URL ? input.toString() : input.url;
    const method = (init.method ?? "GET").toUpperCase();
    calls.push({ method, url, init });
    const route = routes[`${method} ${url}`];
    if (!route) {
      throw new Error(`Solicitud no esperada: ${method} ${url}`);
    }
    return route instanceof Response ? route.clone() : route(init);
  });
  vi.stubGlobal("fetch", fetchMock);
  return { calls, fetchMock };
}
