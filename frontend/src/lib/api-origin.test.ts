import { describe, expect, it } from "vitest";
import { DEFAULT_API_ORIGIN, resolveApiOrigin } from "./api-origin";

describe("resolveApiOrigin", () => {
  it("sin valor usa el backend local en loopback", () => {
    expect(resolveApiOrigin(undefined)).toBe(DEFAULT_API_ORIGIN);
    expect(resolveApiOrigin("  ")).toBe(DEFAULT_API_ORIGIN);
  });

  it.each(["http://127.0.0.1:8090", "http://localhost:9000", "http://[::1]:8090", "https://api.demo.example.test"])(
    "acepta %s",
    (value) => {
      expect(resolveApiOrigin(value)).toBe(new URL(value).origin);
    },
  );

  it.each([
    ["http hacia un host no loopback", "http://192.168.0.10:8090"],
    ["http hacia un dominio", "http://api.example.test"],
    ["otro esquema", "ftp://127.0.0.1"],
    ["credenciales", "https://user:pass@api.example.test"],
    ["ruta", "https://api.example.test/api"],
    ["barra final", "http://127.0.0.1:8090/"],
    ["query", "https://api.example.test?x=1"],
    ["valor no URL", "no es una url"],
  ])("rechaza %s", (_reason, value) => {
    expect(() => resolveApiOrigin(value)).toThrow(/KITLISTO_API_ORIGIN/);
  });
});
