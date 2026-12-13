import { describe, expect, it } from "vitest";
import { buildCsp, createNonce } from "./csp";

describe("CSP", () => {
  it("en producción solo permite scripts propios con nonce, sin eval ni orígenes externos", () => {
    const csp = buildCsp("bm9uY2U=", false);

    expect(csp).toContain("script-src 'self' 'nonce-bm9uY2U=' 'strict-dynamic'");
    expect(csp).toContain("frame-ancestors 'none'");
    expect(csp).toContain("object-src 'none'");
    expect(csp).toContain("base-uri 'none'");
    expect(csp).not.toContain("unsafe-eval");
    expect(csp).not.toContain("unsafe-inline");
    expect(csp).not.toMatch(/https?:/);
  });

  it("en desarrollo agrega solo lo que necesita Next (eval y estilos inline)", () => {
    const csp = buildCsp("bm9uY2U=", true);

    expect(csp).toContain("'unsafe-eval'");
    expect(csp).toContain("style-src 'self' 'unsafe-inline'");
  });

  it("rechaza un nonce que podría inyectar directivas", () => {
    expect(() => buildCsp("x'; script-src *", false)).toThrow("Nonce inválido");
  });

  it("genera nonces distintos en base64", () => {
    const a = createNonce();
    const b = createNonce();
    expect(a).toMatch(/^[A-Za-z0-9+/]+=*$/);
    expect(a).not.toBe(b);
  });
});
