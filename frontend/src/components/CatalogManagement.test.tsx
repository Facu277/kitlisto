import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { listProducts, parsePriceInput } from "@/lib/catalog";
import { CSRF, installFakeFetch, json, noContent, problem } from "@/test/fake-fetch";
import { ProductList } from "./ProductList";
import { StoreManager } from "./StoreManager";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const PRODUCTS = "/api/v1/bookstore/catalog/products";
const FIRST_PAGE = `GET ${PRODUCTS}?page=0&size=20`;

const PRODUCT = {
  id: "p1",
  sku: "CUA-001",
  name: "Cuaderno sintético",
  description: null,
  category: "CUADERNOS",
  brand: "Marca Ficticia",
  price: "2500.00",
  currency: "ARS",
  status: "ACTIVE",
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-01T00:00:00Z",
};
const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: items.length ? 1 : 0 });

function bodyOf(calls: { method: string; init: RequestInit }[], method: string) {
  return JSON.parse(calls.find((c) => c.method === method)!.init.body as string) as Record<string, unknown>;
}

describe("parsePriceInput", () => {
  it("acepta coma o punto decimal y normaliza a 2 decimales", () => {
    expect(parsePriceInput("2500")).toBe("2500.00");
    expect(parsePriceInput(" 2500,5 ")).toBe("2500.50");
    expect(parsePriceInput("$ 0.99")).toBe("0.99");
    expect(parsePriceInput("007")).toBe("7.00");
  });

  it("rechaza negativos, miles, más de 2 decimales y texto", () => {
    for (const bad of ["-1", "1.234,50", "1,234.50", "1.234.567", "10,123", "abc", "", "1e3", "1234567890123"]) {
      expect(parsePriceInput(bad), bad).toBeNull();
    }
  });
});

describe("listProducts con filtros", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("envía búsqueda, categoría y estado en la query solo si están definidos", async () => {
    const { calls } = installFakeFetch({
      [`GET ${PRODUCTS}?page=1&size=20&q=100%25+reciclado&category=CUADERNOS&status=ARCHIVED`]: json(200, page([])),
      [FIRST_PAGE]: json(200, page([])),
    });
    await listProducts(1, { q: " 100% reciclado ", category: "CUADERNOS", status: "ARCHIVED" });
    await listProducts(0, { q: "   ", status: "ACTIVE" });
    expect(calls).toHaveLength(2);
  });
});

describe("ProductList para el propietario", () => {
  beforeEach(() => {
    vi.spyOn(window, "confirm").mockReturnValue(true);
  });
  afterEach(() => vi.restoreAllMocks());

  it("el personal no ve acciones de edición", async () => {
    installFakeFetch({ [FIRST_PAGE]: json(200, page([PRODUCT])) });
    render(<ProductList />);

    expect(await screen.findByText("Cuaderno sintético")).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "Cuadernos" })).toBeInTheDocument();
    expect(screen.getByText("Marca Ficticia")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Nuevo producto|Editar|Archivar/ })).not.toBeInTheDocument();
  });

  it("crea un producto validando SKU y precio antes de enviar", async () => {
    let items: unknown[] = [];
    const { calls } = installFakeFetch({
      [FIRST_PAGE]: () => json(200, page(items)),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${PRODUCTS}`]: () => {
        items = [{ ...PRODUCT, id: "p2", sku: "LAP-01", name: "Lápiz", category: "ESCRITURA", brand: null, price: "350.50" }];
        return json(201, items[0]);
      },
    });
    const user = userEvent.setup();
    render(<ProductList canEdit />);

    await user.click(await screen.findByRole("button", { name: "Nuevo producto" }));
    const form = screen.getByRole("form", { name: "Nuevo producto" });
    await user.type(within(form).getByLabelText("SKU"), "con espacio");
    await user.type(within(form).getByLabelText("Nombre"), "Lápiz");
    await user.type(within(form).getByLabelText("Precio (ARS)"), "1.234,5");
    await user.click(within(form).getByRole("button", { name: "Crear producto" }));
    expect(within(form).getByText(/sin espacios/)).toBeInTheDocument();
    expect(within(form).getByText(/precio válido/)).toBeInTheDocument();
    expect(calls.filter((c) => c.method === "POST")).toHaveLength(0);

    await user.clear(within(form).getByLabelText("SKU"));
    await user.type(within(form).getByLabelText("SKU"), "LAP-01");
    await user.clear(within(form).getByLabelText("Precio (ARS)"));
    await user.type(within(form).getByLabelText("Precio (ARS)"), "350,5");
    await user.selectOptions(within(form).getByLabelText("Categoría"), "ESCRITURA");
    await user.click(within(form).getByRole("button", { name: "Crear producto" }));

    expect(await screen.findByText('Creamos "Lápiz".')).toBeInTheDocument();
    expect(bodyOf(calls, "POST")).toEqual({
      sku: "LAP-01",
      name: "Lápiz",
      description: null,
      category: "ESCRITURA",
      brand: null,
      price: "350.50",
    });
    expect(await screen.findByText("LAP-01")).toBeInTheDocument();
  });

  it("edita enviando solo lo que cambió y muestra el conflicto de SKU del backend", async () => {
    const { calls } = installFakeFetch({
      [FIRST_PAGE]: json(200, page([PRODUCT])),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PATCH ${PRODUCTS}/p1`]: json(200, { ...PRODUCT, brand: null, price: "2600.00" }),
    });
    const user = userEvent.setup();
    render(<ProductList canEdit />);

    await user.click(await screen.findByRole("button", { name: "Editar Cuaderno sintético" }));
    const form = screen.getByRole("form", { name: "Editar Cuaderno sintético" });
    expect(within(form).getByText("CUA-001")).toBeInTheDocument();
    await user.clear(within(form).getByLabelText("Marca (opcional)"));
    await user.clear(within(form).getByLabelText("Precio (ARS)"));
    await user.type(within(form).getByLabelText("Precio (ARS)"), "2600");
    await user.click(within(form).getByRole("button", { name: "Guardar cambios" }));

    expect(await screen.findByText('Guardamos los cambios de "Cuaderno sintético".')).toBeInTheDocument();
    expect(bodyOf(calls, "PATCH")).toEqual({ brand: "", price: "2600.00" });
  });

  it("archiva con confirmación usando DELETE", async () => {
    const { calls } = installFakeFetch({
      [FIRST_PAGE]: json(200, page([PRODUCT])),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`DELETE ${PRODUCTS}/p1`]: noContent(),
    });
    const user = userEvent.setup();
    render(<ProductList canEdit />);

    await user.click(await screen.findByRole("button", { name: "Archivar Cuaderno sintético" }));

    expect(await screen.findByText('"Cuaderno sintético" quedó archivado.')).toBeInTheDocument();
    expect(calls.some((c) => c.method === "DELETE")).toBe(true);
  });

  it("filtra y distingue el vacío por filtros del catálogo vacío", async () => {
    installFakeFetch({
      [FIRST_PAGE]: json(200, page([PRODUCT])),
      [`GET ${PRODUCTS}?page=0&size=20&q=zzz&category=ARTE`]: json(200, page([])),
    });
    const user = userEvent.setup();
    render(<ProductList />);

    await screen.findByText("Cuaderno sintético");
    await user.type(screen.getByLabelText("Buscar"), "zzz");
    await user.selectOptions(screen.getByLabelText("Categoría"), "ARTE");
    await user.click(screen.getByRole("button", { name: "Filtrar" }));

    expect(await screen.findByText("No hay productos que coincidan con los filtros.")).toBeInTheDocument();
  });
});

describe("StoreManager", () => {
  const STORES = "/api/v1/bookstore/stores";
  const STORE = {
    id: "s1",
    name: "Sucursal Centro",
    addressLine: "Calle Ficticia 123",
    city: "Ciudad Ejemplo",
    province: "JUJUY",
    pickupNotes: "Horario ficticio",
    status: "ACTIVE",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
  };

  it("el personal solo ve la lista", async () => {
    installFakeFetch({ [`GET ${STORES}?includeArchived=false`]: json(200, [STORE]) });
    render(<StoreManager canEdit={false} />);

    expect(await screen.findByText("Sucursal Centro")).toBeInTheDocument();
    expect(screen.getByText("Calle Ficticia 123, Ciudad Ejemplo, Jujuy")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Nueva sucursal|Editar|Archivar/ })).not.toBeInTheDocument();
  });

  it("crea una sucursal exigiendo provincia y muestra el nombre duplicado", async () => {
    let duplicate = true;
    const { calls } = installFakeFetch({
      [`GET ${STORES}?includeArchived=false`]: json(200, []),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${STORES}`]: () => (duplicate ? problem(409, "STORE_DUPLICATE") : json(201, STORE)),
    });
    const user = userEvent.setup();
    render(<StoreManager canEdit />);

    expect(await screen.findByText("Todavía no cargaste sucursales.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Nueva sucursal" }));
    const form = screen.getByRole("form", { name: "Nueva sucursal" });
    await user.type(within(form).getByLabelText("Nombre"), "Sucursal Centro");
    await user.type(within(form).getByLabelText("Dirección"), "Calle Ficticia 123");
    await user.type(within(form).getByLabelText("Ciudad"), "Ciudad Ejemplo");
    await user.click(within(form).getByRole("button", { name: "Crear sucursal" }));
    expect(within(form).getByRole("alert")).toHaveTextContent("Completá nombre, dirección, ciudad y provincia.");
    expect(calls.filter((c) => c.method === "POST")).toHaveLength(0);

    await user.selectOptions(within(form).getByLabelText("Provincia"), "JUJUY");
    await user.click(within(form).getByRole("button", { name: "Crear sucursal" }));
    expect(await within(form).findByText("Ya existe una sucursal activa con ese nombre.")).toBeInTheDocument();

    duplicate = false;
    await user.click(within(form).getByRole("button", { name: "Crear sucursal" }));
    expect(await screen.findByText('Guardamos "Sucursal Centro".')).toBeInTheDocument();
    expect(bodyOf(calls, "POST")).toEqual({
      name: "Sucursal Centro",
      addressLine: "Calle Ficticia 123",
      city: "Ciudad Ejemplo",
      province: "JUJUY",
      pickupNotes: null,
    });
  });
});
