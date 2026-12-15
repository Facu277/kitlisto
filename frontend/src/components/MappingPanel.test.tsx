import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { ItemMapping, MappedProduct, VersionMapping } from "@/lib/mappings";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { MappingPanel } from "./MappingPanel";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const MAPPINGS = "/api/v1/bookstore/mappings/v1";

function product(id: string, name: string, overrides: Partial<MappedProduct> = {}): MappedProduct {
  return {
    id,
    sku: `SKU-${id}`,
    name,
    category: "ARTE",
    brand: null,
    price: "1500.00",
    currency: "ARS",
    status: "ACTIVE",
    ...overrides,
  };
}

const CUADERNO = product("p1", "Cuaderno sintético", { category: "CUADERNOS" });
const RESPUESTO = product("p2", "Cuaderno respuesto", { category: "CUADERNOS" });

function item(position: number, overrides: Partial<ItemMapping> = {}): ItemMapping {
  return {
    position,
    category: "ARTE",
    description: `Artículo ficticio ${position}`,
    quantity: 1,
    mandatory: true,
    notes: null,
    primary: null,
    substitutes: [],
    ...overrides,
  };
}

function mapping(overrides: Partial<VersionMapping> = {}): VersionMapping {
  return {
    list: {
      versionId: "v1",
      listId: "l1",
      institutionName: "Escuela Ejemplo Norte",
      institutionSlug: "escuela-ejemplo-norte",
      year: 2027,
      level: "PRIMARIO",
      gradeName: "1er grado",
      division: null,
      versionNumber: 1,
      publishedAt: "2026-12-01T00:00:00Z",
      itemCount: 2,
    },
    current: true,
    coverage: { totalItems: 2, mappedItems: 1, mandatoryUnmapped: 1 },
    items: [
      item(1, { category: "CUADERNOS", primary: CUADERNO, substitutes: [RESPUESTO] }),
      item(2, { description: "Témperas ficticias" }),
    ],
    ...overrides,
  };
}

const catalogPage = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 });

describe("MappingPanel", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.clearAllMocks();
  });

  it("muestra cobertura, principal y sustitutos; el personal no ve acciones", async () => {
    installFakeFetch({ [`GET ${MAPPINGS}`]: json(200, mapping()) });
    render(<MappingPanel versionId="v1" />);

    expect(
      await screen.findByText("1 de 2 artículos tienen producto. 1 obligatorio no tiene producto."),
    ).toBeInTheDocument();
    const rows = screen.getAllByRole("row");
    expect(within(rows[1]!).getByText("Cuaderno sintético")).toBeInTheDocument();
    expect(within(rows[1]!).getByText("Cuaderno respuesto")).toBeInTheDocument();
    expect(within(rows[2]!).getByText("Sin producto")).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("el propietario busca en el catálogo, elige principal y sustituto y guarda", async () => {
    const PRINCIPAL = { ...product("p3", "Témperas 6 colores"), description: null, createdAt: "", updatedAt: "" };
    const SUSTITUTO = { ...product("p4", "Témperas 12 colores"), description: null, createdAt: "", updatedAt: "" };
    const saved = item(2, {
      description: "Témperas ficticias",
      primary: product("p3", "Témperas 6 colores"),
      substitutes: [product("p4", "Témperas 12 colores")],
    });
    const { calls } = installFakeFetch({
      [`GET ${MAPPINGS}`]: json(200, mapping()),
      "GET /api/v1/bookstore/catalog/products?page=0&size=20&q=t%C3%A9mperas&category=ARTE": json(
        200,
        catalogPage([PRINCIPAL, SUSTITUTO]),
      ),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${MAPPINGS}/items/2`]: json(200, saved),
    });
    render(<MappingPanel versionId="v1" canEdit />);

    await userEvent.click(await screen.findByRole("button", { name: "Asignar productos del artículo 2" }));
    expect(screen.getByRole("heading", { name: "Artículo 2: Témperas ficticias" })).toBeInTheDocument();
    expect(screen.getByLabelText("Categoría")).toHaveValue("ARTE");
    await userEvent.type(screen.getByLabelText("Buscar producto"), "témperas");
    await userEvent.click(screen.getByRole("button", { name: "Buscar" }));

    const results = await screen.findByRole("list", { name: "Resultados de la búsqueda" });
    expect(within(results).getByRole("button", { name: "Agregar como sustituto Témperas 6 colores" })).toBeDisabled();
    await userEvent.click(within(results).getByRole("button", { name: "Usar como principal Témperas 6 colores" }));
    expect(within(results).getByRole("button", { name: "Usar como principal Témperas 6 colores" })).toBeDisabled();
    await userEvent.click(within(results).getByRole("button", { name: "Agregar como sustituto Témperas 12 colores" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    expect(await screen.findByText("Guardamos las equivalencias del artículo 2.")).toBeInTheDocument();
    const put = calls.find((c) => c.method === "PUT")!;
    expect(JSON.parse(put.init.body as string)).toEqual({ primaryProductId: "p3", substituteProductIds: ["p4"] });
    expect((put.init.headers as Record<string, string>)[CSRF.headerName]).toBe(CSRF.token);
    expect(screen.getByText("2 de 2 artículos tienen producto.")).toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: /Artículo 2:/ })).not.toBeInTheDocument();
  });

  it("quitar el principal promueve al primer sustituto y se puede reordenar", async () => {
    const tercero = product("p5", "Cuaderno tercero", { category: "CUADERNOS" });
    const { calls } = installFakeFetch({
      [`GET ${MAPPINGS}`]: json(
        200,
        mapping({ items: [item(1, { primary: CUADERNO, substitutes: [RESPUESTO, tercero] })] }),
      ),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${MAPPINGS}/items/1`]: json(200, item(1, { primary: RESPUESTO, substitutes: [tercero] })),
    });
    render(<MappingPanel versionId="v1" canEdit />);

    await userEvent.click(await screen.findByRole("button", { name: "Editar productos del artículo 1" }));
    await userEvent.click(screen.getByRole("button", { name: "↓ Bajar sustituto 1" }));
    await userEvent.click(screen.getByRole("button", { name: "Quitar producto principal" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    await screen.findByText("Guardamos las equivalencias del artículo 1.");
    expect(JSON.parse(calls.find((c) => c.method === "PUT")!.init.body as string)).toEqual({
      primaryProductId: "p5",
      substituteProductIds: ["p2"],
    });
  });

  it("muestra el error del backend al guardar y no cierra el editor", async () => {
    installFakeFetch({
      [`GET ${MAPPINGS}`]: json(200, mapping()),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${MAPPINGS}/items/1`]: problem(400, "MAPPING_INVALID"),
    });
    render(<MappingPanel versionId="v1" canEdit />);
    await userEvent.click(await screen.findByRole("button", { name: "Editar productos del artículo 1" }));
    await userEvent.click(screen.getByRole("button", { name: "Guardar" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("deben ser de tu catálogo");
    expect(screen.getByRole("heading", { name: /Artículo 1:/ })).toBeInTheDocument();
  });

  it("con un producto archivado lo marca y no permite guardar hasta reemplazarlo", async () => {
    const archivado = product("p9", "Cuaderno viejo", { status: "ARCHIVED" });
    installFakeFetch({ [`GET ${MAPPINGS}`]: json(200, mapping({ items: [item(1, { primary: archivado })] })) });
    render(<MappingPanel versionId="v1" canEdit />);

    expect(await screen.findByText("archivado")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Editar productos del artículo 1" }));
    expect(screen.getByRole("button", { name: "Guardar" })).toBeDisabled();
    await userEvent.click(screen.getByRole("button", { name: "Quitar producto principal" }));
    expect(screen.getByRole("button", { name: "Guardar" })).toBeEnabled();
  });

  it("una versión reemplazada es de solo lectura incluso para el propietario", async () => {
    installFakeFetch({ [`GET ${MAPPINGS}`]: json(200, mapping({ current: false })) });
    render(<MappingPanel versionId="v1" canEdit />);

    expect(await screen.findByText(/versión reemplazada son de solo lectura/)).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("no muestra nada si la lista no está disponible (404) y avisa ante otros errores", async () => {
    installFakeFetch({ [`GET ${MAPPINGS}`]: problem(404, "NOT_FOUND") });
    const { container, unmount } = render(<MappingPanel versionId="v1" />);
    await vi.waitFor(() => expect(container).toBeEmptyDOMElement());
    unmount();

    installFakeFetch({ [`GET ${MAPPINGS}`]: problem(500, "INTERNAL_ERROR") });
    render(<MappingPanel versionId="v1" />);
    expect(await screen.findByRole("alert")).toHaveTextContent("No pudimos cargar las equivalencias");
  });

  it("sin sesión redirige al login", async () => {
    installFakeFetch({ [`GET ${MAPPINGS}`]: problem(401, "UNAUTHENTICATED") });
    render(<MappingPanel versionId="v1" />);
    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/login"));
  });
});
