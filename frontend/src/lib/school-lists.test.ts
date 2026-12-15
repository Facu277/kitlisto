import { afterEach, describe, expect, it, vi } from "vitest";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { ApiError } from "./api";
import { emptyItem, moveItem, toEditable, validateItems, type EditableItem } from "./list-editor";
import {
  errorMessage,
  formatDate,
  getPublished,
  listPublished,
  listTitle,
  saveDraftItems,
  type ListItem,
} from "./school-lists";

const LIST_ID = "00000000-0000-4000-8000-0000000000a1";

function row(changes: Partial<EditableItem> = {}): EditableItem {
  return { ...emptyItem(), description: "Cuaderno ficticio", ...changes };
}

describe("school-lists API", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("guardar el borrador usa PUT con CSRF, la revisión y sin identificar a la institución", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT /api/v1/institutions/me/lists/${LIST_ID}/draft/items`]: json(200, { id: "v", items: [] }),
    });

    await saveDraftItems(LIST_ID, 3, [
      { category: "CUADERNOS", description: "Cuaderno", quantity: 2, mandatory: true, notes: null },
    ]);

    const put = calls.find((c) => c.method === "PUT")!;
    expect((put.init.headers as Record<string, string>)["X-XSRF-TOKEN"]).toBe(CSRF.token);
    const body = JSON.parse(put.init.body as string) as Record<string, unknown>;
    expect(body.revision).toBe(3);
    expect(JSON.stringify(body)).not.toMatch(/tenant|institution/i);
  });

  it("los filtros de listas publicadas van en la query y los ids se codifican", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/bookstore/school-lists?year=2027&institution=escuela-ejemplo-norte&page=0&size=20": json(200, {
        items: [],
        page: 0,
        size: 20,
        totalElements: 0,
        totalPages: 0,
      }),
      "GET /api/v1/bookstore/school-lists/a%2Fb": problem(404, "NOT_FOUND"),
    });

    await listPublished(-1, { year: 2027, institution: "escuela-ejemplo-norte" });
    await expect(getPublished("a/b")).rejects.toBeInstanceOf(ApiError);
    expect(calls.map((c) => c.url)).toHaveLength(2);
  });

  it("traduce los códigos del backend a mensajes sin detalles técnicos", () => {
    expect(errorMessage(new ApiError(409, "REVISION_CONFLICT"), "x")).toMatch(/cambió/);
    expect(errorMessage(new ApiError(409, "INSTITUTION_NOT_VERIFIED"), "x")).toMatch(/no está verificada/);
    expect(errorMessage(new ApiError(403, "FORBIDDEN"), "x")).toMatch(/permiso/);
    expect(errorMessage(new ApiError(500, "INTERNAL_ERROR"), "genérico")).toBe("genérico");
    expect(errorMessage(new Error("boom"), "genérico")).toBe("genérico");
  });

  it("arma el título con grado, división opcional y ciclo", () => {
    expect(listTitle({ gradeName: "1.er grado", division: "A", year: 2027 })).toBe("1.er grado · División A · 2027");
    expect(listTitle({ gradeName: "Sala de 4", division: null, year: 2027 })).toBe("Sala de 4 · 2027");
  });
});

describe("list-editor", () => {
  it("valida con los límites del backend y normaliza espacios y notas vacías", () => {
    const ok = validateItems([row({ description: "  Lápiz  ", quantity: "3", notes: "   " })]);
    expect(ok).toEqual({
      ok: true,
      items: [{ category: "OTROS", description: "Lápiz", quantity: 3, mandatory: true, notes: null }],
    });

    const bad = [
      row({ description: " " }),
      row({ description: "x".repeat(301) }),
      row({ quantity: "0" }),
      row({ quantity: "1000" }),
      row({ quantity: "2.5" }),
      row({ description: "Con\u0000control" }),
      row({ notes: "n".repeat(501) }),
    ];
    const result = validateItems(bad);
    expect(result.ok).toBe(false);
    if (!result.ok) expect(Object.keys(result.errors)).toHaveLength(bad.length);

    expect(validateItems([row({ notes: "línea 1\nlínea 2" })]).ok).toBe(true);
    const tooMany = validateItems(Array.from({ length: 201 }, () => row()));
    expect(tooMany.ok).toBe(false);
    if (!tooMany.ok) expect(tooMany.general).toMatch(/200/);
  });

  it("mueve filas sin salirse de los bordes y conserva claves estables", () => {
    const items: ListItem[] = [1, 2, 3].map((n) => ({
      position: n,
      category: "OTROS",
      description: `A${n}`,
      quantity: 1,
      mandatory: true,
      notes: null,
    }));
    const rows = toEditable(items);
    expect(moveItem(rows, 0, 1).map((r) => r.description)).toEqual(["A2", "A1", "A3"]);
    expect(moveItem(rows, 0, -1)).toBe(rows);
    expect(moveItem(rows, 2, 1)).toBe(rows);
    expect(new Set(rows.map((r) => r.key)).size).toBe(3);
  });
});

describe("formatDate", () => {
  it("muestra una fecha sin hora tal cual, sin correrla por la zona horaria", () => {
    expect(formatDate("2027-03-31")).toBe("31/03/2027");
    expect(formatDate("2027-01-01")).toBe("01/01/2027");
  });

  it("formatea un instante y tolera valores vacíos o inválidos", () => {
    expect(formatDate("2026-12-15T15:00:00Z")).toBe("15/12/2026");
    // 02:00 UTC del 15 es todavía el 14 en Argentina, sea cual sea la zona del navegador.
    expect(formatDate("2026-12-15T02:00:00Z")).toBe("14/12/2026");
    expect(formatDate(null)).toBe("");
    expect(formatDate("no-es-fecha")).toBe("");
  });
});
