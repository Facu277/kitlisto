/** Destino por defecto del proxy: backend en perfil local (application-local.yml, solo 127.0.0.1). */
export const DEFAULT_API_ORIGIN = "http://127.0.0.1:8090";

const LOOPBACK_HOSTS = new Set(["127.0.0.1", "localhost", "[::1]"]);

/**
 * Valida el origen del backend al que se reenvía /api/v1/**. Se aceptan solo:
 * - http hacia loopback (desarrollo local), o
 * - https hacia un host configurado explícitamente (demo detrás de TLS).
 * Sin credenciales, ruta, query ni fragmento: el valor debe ser un origen puro.
 * Un valor inválido aborta el arranque/compilación del frontend.
 */
export function resolveApiOrigin(raw: string | undefined): string {
  const value = raw?.trim() ? raw.trim() : DEFAULT_API_ORIGIN;
  let url: URL;
  try {
    url = new URL(value);
  } catch {
    throw new Error("KITLISTO_API_ORIGIN no es una URL válida.");
  }
  if (url.username || url.password) {
    throw new Error("KITLISTO_API_ORIGIN no puede incluir credenciales.");
  }
  if ((url.pathname !== "/" && url.pathname !== "") || url.search || url.hash || value.endsWith("/")) {
    throw new Error("KITLISTO_API_ORIGIN debe ser solo un origen (esquema://host:puerto), sin ruta.");
  }
  if (url.protocol === "http:") {
    if (!LOOPBACK_HOSTS.has(url.hostname)) {
      throw new Error("KITLISTO_API_ORIGIN con http solo se permite hacia loopback; usar https.");
    }
  } else if (url.protocol !== "https:") {
    throw new Error("KITLISTO_API_ORIGIN debe usar http (loopback) o https.");
  }
  return url.origin;
}
