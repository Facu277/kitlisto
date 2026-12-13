import { describe, expect, it } from "vitest";
import { installFakeFetch, json } from "@/test/fake-fetch";
import { formatPrice, listProducts } from "./catalog";

describe("formatPrice", () => {
  it.each([
    ["0.00", "$ 0,00"],
    ["999.99", "$ 999,99"],
    ["1234.50", "$ 1.234,50"],
    ["12345678901234567.10", "$ 12.345.678.901.234.567,10"],
  ])("%s ARS → %s (sin coma flotante)", (price, expected) => {
    expect(formatPrice(price, "ARS")).toBe(expected);
  });

  it("muestra tal cual un valor con formato inesperado", () => {
    expect(formatPrice("12,5", "ARS")).toBe("12,5 ARS");
  });
});

describe("listProducts", () => {
  it("pide la página indicada con tamaño fijo y sin parámetros de tenant", async () => {
    const empty = { items: [], page: 2, size: 20, totalElements: 0, totalPages: 0 };
    const { calls } = installFakeFetch({ "GET /api/v1/bookstore/catalog/products?page=2&size=20": json(200, empty) });

    await listProducts(2);

    expect(calls[0]?.url).not.toMatch(/tenant|bookstore(Id)?=/i);
  });

  it("normaliza una página inválida a 0", async () => {
    const empty = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };
    const { calls } = installFakeFetch({ "GET /api/v1/bookstore/catalog/products?page=0&size=20": json(200, empty) });

    await listProducts(-3);

    expect(calls).toHaveLength(1);
  });
});
