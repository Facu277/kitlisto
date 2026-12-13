/**
 * Content-Security-Policy de las páginas del frontend, con nonce por solicitud para los scripts de Next.
 * Sin orígenes externos: KitListo no carga fuentes, scripts ni imágenes de terceros.
 * En desarrollo Next necesita 'unsafe-eval' (React refresh) y estilos inline (HMR).
 */
export function buildCsp(nonce: string, isDev: boolean): string {
  if (!/^[A-Za-z0-9+/=]+$/.test(nonce)) {
    throw new Error("Nonce inválido");
  }
  const scriptSrc = [`'self'`, `'nonce-${nonce}'`, `'strict-dynamic'`, ...(isDev ? [`'unsafe-eval'`] : [])];
  const styleSrc = isDev ? [`'self'`, `'unsafe-inline'`] : [`'self'`, `'nonce-${nonce}'`];
  const directives: Record<string, string[]> = {
    "default-src": [`'self'`],
    "script-src": scriptSrc,
    "style-src": styleSrc,
    "img-src": [`'self'`, "data:", "blob:"],
    "font-src": [`'self'`],
    "connect-src": [`'self'`],
    "object-src": [`'none'`],
    "base-uri": [`'none'`],
    "form-action": [`'self'`],
    "frame-ancestors": [`'none'`],
  };
  return Object.entries(directives)
    .map(([name, values]) => `${name} ${values.join(" ")}`)
    .join("; ");
}

/** Nonce aleatorio (128 bits, base64) con la Web Crypto API (disponible en el runtime de Next y en Node). */
export function createNonce(): string {
  const bytes = new Uint8Array(16);
  crypto.getRandomValues(bytes);
  return btoa(String.fromCharCode(...bytes));
}
