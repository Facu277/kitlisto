/**
 * Cliente HTTP del frontend. Todas las solicitudes van al mismo origen (/api/v1, reenviado al backend por
 * next.config.ts) con la cookie de sesión. Las solicitudes que modifican estado llevan el token CSRF obtenido
 * de /auth/csrf justo antes (el token rota en el login y su cookie cambia de nombre en demo).
 * Nunca se registran cuerpos de solicitudes ni respuestas (contienen credenciales o datos personales).
 */

const API_BASE = "/api/v1";

type Method = "GET" | "POST" | "PUT" | "PATCH" | "DELETE";

/** Error de la API con el código estable del backend (Problem Details: `code`). */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string | null,
    /** Cuerpo Problem Details completo (p. ej. el reporte de una importación rechazada); nunca se registra. */
    readonly problem: Record<string, unknown> | null = null,
  ) {
    super(`HTTP ${status}${code ? ` (${code})` : ""}`);
    this.name = "ApiError";
  }
}

interface CsrfResponse {
  headerName: string;
  token: string;
}

function assertRelativePath(path: string): void {
  // Solo rutas relativas de la API: impide que un valor arme una URL hacia otro origen.
  if (!path.startsWith("/") || path.startsWith("//") || path.includes("://") || path.includes("\\")) {
    throw new Error("Ruta de API inválida");
  }
}

async function send(method: Method, path: string, init: { headers?: Record<string, string>; body?: BodyInit }) {
  assertRelativePath(path);
  return fetch(`${API_BASE}${path}`, {
    method,
    credentials: "same-origin",
    cache: "no-store",
    headers: { Accept: "application/json", ...init.headers },
    body: init.body,
  });
}

async function toApiError(response: Response): Promise<ApiError> {
  let code: string | null = null;
  let body: Record<string, unknown> | null = null;
  const contentType = response.headers.get("Content-Type") ?? "";
  if (contentType.includes("json")) {
    try {
      const problem: unknown = await response.json();
      if (problem && typeof problem === "object") {
        body = problem as Record<string, unknown>;
        if (typeof body.code === "string") code = body.code;
      }
    } catch {
      // Cuerpo ilegible: se conserva solo el estado HTTP.
    }
  }
  return new ApiError(response.status, code, body);
}

async function csrfHeader(): Promise<Record<string, string>> {
  const response = await send("GET", "/auth/csrf", {});
  if (!response.ok) {
    throw await toApiError(response);
  }
  const csrf = (await response.json()) as CsrfResponse;
  return { [csrf.headerName]: csrf.token };
}

/**
 * Ejecuta una solicitud a la API. Devuelve el JSON del cuerpo, o `undefined` si la respuesta no tiene contenido.
 * Lanza {@link ApiError} si el estado no es 2xx. `extraHeaders`: p. ej. Idempotency-Key o el enlace del pedido
 * (nunca en la URL).
 */
export async function apiRequest<T>(
  method: Method,
  path: string,
  body?: unknown,
  extraHeaders: Record<string, string> = {},
): Promise<T> {
  const headers: Record<string, string> = { ...extraHeaders, ...(method === "GET" ? {} : await csrfHeader()) };
  let payload: string | undefined;
  if (body !== undefined) {
    headers["Content-Type"] = "application/json";
    payload = JSON.stringify(body);
  }
  return parse<T>(await send(method, path, { headers, body: payload }), path);
}

/** POST de un archivo sin convertir (p. ej. CSV): los bytes van tal cual, con su tipo de contenido. */
export async function apiPostFile<T>(path: string, contentType: string, body: Blob | ArrayBuffer): Promise<T> {
  const headers = { ...(await csrfHeader()), "Content-Type": contentType };
  return parse<T>(await send("POST", path, { headers, body }), path);
}

/**
 * Evento de ventana que avisa que la sesión venció (401 UNAUTHENTICATED fuera de /auth). SessionGate y AdminGate lo
 * escuchan y llevan al login: así una acción que falla por inactividad no queda con un error genérico.
 */
export const SESSION_EXPIRED_EVENT = "kitlisto:session-expired";

async function parse<T>(response: Response, path: string): Promise<T> {
  if (!response.ok) {
    const error = await toApiError(response);
    if (
      error.status === 401 &&
      error.code === "UNAUTHENTICATED" &&
      !path.startsWith("/auth/") &&
      typeof window !== "undefined"
    ) {
      window.dispatchEvent(new Event(SESSION_EXPIRED_EVENT));
    }
    throw error;
  }
  if (response.status === 204 || response.status === 202 || response.headers.get("Content-Length") === "0") {
    return undefined as T;
  }
  return (await response.json()) as T;
}
