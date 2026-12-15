import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { installFakeFetch, json, problem } from "@/test/fake-fetch";
import { ProductList } from "./ProductList";

const replace = vi.fn();
// Router estable, como el de Next (un objeto nuevo por render relanzaría los efectos).
const router = { replace, push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const URL_PAGE = (page: number) => `GET /api/v1/bookstore/catalog/products?page=${page}&size=20`;

function product(n: number) {
  return {
    id: `00000000-0000-4000-8000-0000000001${String(n).padStart(2, "0")}`,
    sku: `SKU-EJ-${n}`,
    name: `Cuaderno sintético ${n}`,
    description: n === 1 ? "Tapa dura, 48 hojas" : null,
    price: "1234.50",
    currency: "ARS",
    status: "ACTIVE",
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
  };
}

function page(pageIndex: number, items: unknown[], totalElements: number, totalPages: number) {
  return json(200, { items, page: pageIndex, size: 20, totalElements, totalPages });
}

describe("ProductList", () => {
  beforeEach(() => {
    replace.mockReset();
  });

  it("muestra los productos con precio en ARS", async () => {
    installFakeFetch({ [URL_PAGE(0)]: page(0, [product(1), product(2)], 2, 1) });
    render(<ProductList />);

    const table = await screen.findByRole("table");
    expect(within(table).getByText("Cuaderno sintético 1")).toBeInTheDocument();
    expect(within(table).getByText("Tapa dura, 48 hojas")).toBeInTheDocument();
    expect(within(table).getAllByText("$ 1.234,50")).toHaveLength(2);
    expect(screen.getByText("Página 1 de 1")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Anterior" })).toBeDisabled();
    expect(screen.getByRole("button", { name: "Siguiente" })).toBeDisabled();
  });

  it("estado vacío", async () => {
    installFakeFetch({ [URL_PAGE(0)]: page(0, [], 0, 0) });
    render(<ProductList />);

    expect(await screen.findByText("Todavía no hay productos en el catálogo.")).toBeInTheDocument();
  });

  it("pagina hacia adelante y atrás", async () => {
    const { calls } = installFakeFetch({
      [URL_PAGE(0)]: page(0, [product(1)], 21, 2),
      [URL_PAGE(1)]: page(1, [product(21)], 21, 2),
    });
    render(<ProductList />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "Siguiente" }));
    expect(await screen.findByText("Cuaderno sintético 21")).toBeInTheDocument();
    expect(screen.getByText("Página 2 de 2")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Anterior" }));
    expect(await screen.findByText("Cuaderno sintético 1")).toBeInTheDocument();
    expect(calls.map((c) => c.url)).toEqual([
      "/api/v1/bookstore/catalog/products?page=0&size=20",
      "/api/v1/bookstore/catalog/products?page=1&size=20",
      "/api/v1/bookstore/catalog/products?page=0&size=20",
    ]);
  });

  it("error con reintento", async () => {
    let fail = true;
    installFakeFetch({
      [URL_PAGE(0)]: () => (fail ? problem(500, "INTERNAL_ERROR") : page(0, [product(1)], 1, 1)),
    });
    render(<ProductList />);

    expect(await screen.findByText("No pudimos cargar el catálogo. Intentá de nuevo.")).toBeInTheDocument();
    fail = false;
    await userEvent.setup().click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByText("Cuaderno sintético 1")).toBeInTheDocument();
  });

  it("sin permiso (403) lo informa", async () => {
    installFakeFetch({ [URL_PAGE(0)]: problem(403, "FORBIDDEN") });
    render(<ProductList />);

    expect(await screen.findByText("No tenés permiso para ver el catálogo.")).toBeInTheDocument();
  });

  it("sesión expirada (401) redirige a /login", async () => {
    installFakeFetch({ [URL_PAGE(0)]: problem(401, "UNAUTHENTICATED") });
    render(<ProductList />);

    await waitFor(() => expect(replace).toHaveBeenCalledWith("/login"));
  });
});
