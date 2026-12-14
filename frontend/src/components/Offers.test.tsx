import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import type { OfferDetail, ProductOption } from "@/lib/offers";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { OfferEditor } from "./OfferEditor";
import { CreateOfferForm, OfferList } from "./Offers";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

const OFFERS = "/api/v1/bookstore/offers";
const STORES = "GET /api/v1/bookstore/stores?includeArchived=false";

function option(id: string, name: string, price: string): ProductOption {
  return { id, sku: `SKU-${id}`, name, category: "CUADERNOS", brand: null, price, currency: "ARS", status: "ACTIVE" };
}

const LIST = {
  versionId: "v1",
  listId: "l1",
  institutionName: "Escuela Ejemplo Norte",
  institutionSlug: "escuela-ejemplo-norte",
  year: 2027,
  level: "INICIAL" as const,
  gradeName: "Sala de 4",
  division: null,
  versionNumber: 1,
  publishedAt: "2026-12-01T00:00:00Z",
  itemCount: 2,
};

function detail(overrides: Partial<OfferDetail> = {}): OfferDetail {
  return {
    offer: {
      id: "o1",
      listVersionId: "v1",
      title: "Kit Sala de 4",
      description: null,
      status: "DRAFT",
      price: null,
      currency: "ARS",
      availableKits: 0,
      validFrom: null,
      validUntil: null,
      payAtStore: false,
      deposit: null,
      payOnline: false,
      revision: 3,
      createdAt: "2026-12-01T00:00:00Z",
      updatedAt: "2026-12-01T00:00:00Z",
    },
    list: LIST,
    listCurrent: true,
    storeIds: [],
    items: [
      {
        position: 1,
        category: "CUADERNOS",
        description: "Cuaderno ficticio",
        requestedQuantity: 2,
        mandatory: true,
        notes: null,
        options: [option("p1", "Cuaderno A", "1000.00"), option("p2", "Cuaderno B", "1200.00")],
        product: option("p1", "Cuaderno A", "1000.00"),
        quantity: 2,
      },
      {
        position: 2,
        category: "ARTE",
        description: "Témperas ficticias",
        requestedQuantity: 1,
        mandatory: false,
        notes: null,
        options: [option("p3", "Témperas", "2500.50")],
        product: option("p3", "Témperas", "2500.50"),
        quantity: 1,
      },
    ],
    suggestedPrice: "4500.50",
    readiness: {
      ready: false,
      missing: ["PRICE_MISSING", "STORE_MISSING", "PAYMENT_MISSING", "VALIDITY_MISSING"],
      mandatoryMissing: 0,
    },
    ...overrides,
  };
}

const STORE = {
  id: "s1",
  name: "Sucursal Centro",
  addressLine: "Calle Ficticia 123",
  city: "Ciudad Ejemplo",
  province: "JUJUY",
  pickupNotes: null,
  status: "ACTIVE",
  createdAt: "2026-12-01T00:00:00Z",
  updatedAt: "2026-12-01T00:00:00Z",
};

function bodyOf(calls: { method: string; url: string; init: RequestInit }[], url: string) {
  return JSON.parse(calls.find((c) => c.method === "PUT" && c.url === url)!.init.body as string) as Record<
    string,
    unknown
  >;
}

afterEach(() => {
  vi.unstubAllGlobals();
  vi.clearAllMocks();
});

describe("OfferList", () => {
  it("lista las ofertas con su lista y filtra por estado", async () => {
    const summary = { offer: detail().offer, list: LIST, lineCount: 2 };
    const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 });
    const { calls } = installFakeFetch({
      [`GET ${OFFERS}?page=0&size=20`]: json(200, page([summary])),
      [`GET ${OFFERS}?page=0&size=20&status=PUBLISHED`]: json(200, page([])),
    });
    render(<OfferList />);

    const link = await screen.findByRole("link", { name: "Kit Sala de 4" });
    expect(link).toHaveAttribute("href", "/offers/o1");
    expect(screen.getByRole("cell", { name: "Escuela Ejemplo Norte · Sala de 4 · 2027" })).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "Borrador" })).toBeInTheDocument();

    await userEvent.selectOptions(screen.getByLabelText("Estado"), "PUBLISHED");
    expect(await screen.findByText("Todavía no hay ofertas con ese estado.")).toBeInTheDocument();
    expect(calls).toHaveLength(2);
  });
});

describe("CreateOfferForm", () => {
  it("crea la oferta precargada y abre el editor", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${OFFERS}`]: json(201, detail()),
    });
    render(<CreateOfferForm versionId="v1" defaultTitle="Kit completo" />);

    await userEvent.click(screen.getByRole("button", { name: "Crear oferta" }));
    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/offers/o1"));
    expect(JSON.parse(calls.find((c) => c.method === "POST")!.init.body as string)).toEqual({
      listVersionId: "v1",
      title: "Kit completo",
      fromMappings: true,
    });
  });

  it("explica si la versión fue reemplazada", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${OFFERS}`]: problem(409, "LIST_VERSION_NOT_CURRENT"),
    });
    render(<CreateOfferForm versionId="v1" defaultTitle="Kit" />);
    await userEvent.click(screen.getByRole("button", { name: "Crear oferta" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("versión vigente");
  });
});

describe("OfferEditor", () => {
  it("el personal ve la oferta y lo que falta, sin poder editar", async () => {
    installFakeFetch({ [`GET ${OFFERS}/o1`]: json(200, detail()), [STORES]: json(200, [STORE]) });
    render(<OfferEditor offerId="o1" />);

    expect(await screen.findByRole("heading", { name: "Kit Sala de 4" })).toBeInTheDocument();
    expect(screen.getByText("Falta el precio final del kit.")).toBeInTheDocument();
    expect(screen.getByText("$ 4.500,50")).toBeInTheDocument();
    expect(screen.getByLabelText("Cantidad del artículo 1")).toBeDisabled();
    expect(screen.queryByRole("button", { name: /Guardar/ })).not.toBeInTheDocument();
  });

  it("el propietario arma el kit: saca un opcional, usa un sustituto y cambia la cantidad", async () => {
    const saved = detail({ offer: { ...detail().offer, revision: 4 }, suggestedPrice: "3600.00" });
    const { calls } = installFakeFetch({
      [`GET ${OFFERS}/o1`]: json(200, detail()),
      [STORES]: json(200, [STORE]),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${OFFERS}/o1/items`]: json(200, saved),
    });
    render(<OfferEditor offerId="o1" canEdit />);

    await userEvent.click(await screen.findByLabelText("Incluir artículo 2"));
    await userEvent.selectOptions(screen.getByLabelText("Producto del artículo 1"), "p2");
    const quantity = screen.getByLabelText("Cantidad del artículo 1");
    await userEvent.clear(quantity);
    await userEvent.type(quantity, "3");
    await userEvent.click(screen.getByRole("button", { name: "Guardar kit" }));

    expect(await screen.findByText("Guardamos el kit.")).toBeInTheDocument();
    expect(bodyOf(calls, `${OFFERS}/o1/items`)).toEqual({
      revision: 3,
      items: [{ position: 1, productId: "p2", quantity: 3 }],
    });
    expect(screen.getByText("$ 3.600,00")).toBeInTheDocument();
  });

  it("valida la cantidad antes de enviar", async () => {
    const { calls } = installFakeFetch({ [`GET ${OFFERS}/o1`]: json(200, detail()), [STORES]: json(200, [STORE]) });
    render(<OfferEditor offerId="o1" canEdit />);
    const quantity = await screen.findByLabelText("Cantidad del artículo 1");
    await userEvent.clear(quantity);
    await userEvent.type(quantity, "0");
    await userEvent.click(screen.getByRole("button", { name: "Guardar kit" }));

    expect(screen.getByRole("alert")).toHaveTextContent("entre 1 y 999");
    expect(calls.filter((c) => c.method === "PUT")).toHaveLength(0);
  });

  it("guarda precio, vigencia, sucursal y seña porcentual", async () => {
    const ready = detail({
      offer: { ...detail().offer, revision: 4, price: "20000.50", payAtStore: true },
      storeIds: ["s1"],
      readiness: { ready: true, missing: [], mandatoryMissing: 0 },
    });
    const { calls } = installFakeFetch({
      [`GET ${OFFERS}/o1`]: json(200, detail()),
      [STORES]: json(200, [STORE]),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${OFFERS}/o1`]: json(200, ready),
    });
    render(<OfferEditor offerId="o1" canEdit />);

    const price = await screen.findByLabelText("Precio final del kit (ARS)");
    await userEvent.type(price, "20.000,50");
    await userEvent.click(screen.getByRole("button", { name: "Guardar datos" }));
    expect(screen.getByRole("alert")).toHaveTextContent("sin separador de miles");

    await userEvent.clear(price);
    await userEvent.type(price, "20000,50");
    await userEvent.type(screen.getByLabelText("Vigente hasta"), "2027-03-31");
    await userEvent.click(screen.getByRole("checkbox", { name: /Sucursal Centro/ }));
    await userEvent.click(screen.getByRole("checkbox", { name: "Pago total en el local" }));
    await userEvent.selectOptions(screen.getByLabelText("Seña"), "PERCENT");
    await userEvent.type(screen.getByLabelText("Porcentaje de seña"), "20");
    await userEvent.click(screen.getByRole("button", { name: "Guardar datos" }));

    expect(await screen.findByText("La oferta está completa.")).toBeInTheDocument();
    expect(bodyOf(calls, `${OFFERS}/o1`)).toEqual({
      revision: 3,
      title: "Kit Sala de 4",
      description: null,
      price: "20000.50",
      validFrom: null,
      validUntil: "2027-03-31",
      storeIds: ["s1"],
      payAtStore: true,
      deposit: { type: "PERCENT", value: "20" },
      payOnline: false,
    });
  });

  it("avisa si la oferta cambió en otra pestaña", async () => {
    installFakeFetch({
      [`GET ${OFFERS}/o1`]: json(200, detail()),
      [STORES]: json(200, [STORE]),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${OFFERS}/o1/items`]: problem(409, "REVISION_CONFLICT"),
    });
    render(<OfferEditor offerId="o1" canEdit />);
    await userEvent.click(await screen.findByRole("button", { name: "Guardar kit" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("La oferta cambió desde que la abriste");
  });

  it("con la lista no disponible muestra el kit sin permitir editarlo", async () => {
    const hidden = detail({
      list: null,
      listCurrent: false,
      items: [{ ...detail().items[0]!, category: null, description: null, mandatory: null, options: [] }],
      readiness: { ready: false, missing: ["LIST_UNAVAILABLE"], mandatoryMissing: 0 },
    });
    installFakeFetch({ [`GET ${OFFERS}/o1`]: json(200, hidden), [STORES]: json(200, []) });
    render(<OfferEditor offerId="o1" canEdit />);

    expect(await screen.findByText("La lista escolar ya no está disponible.")).toBeInTheDocument();
    const kit = screen.getByRole("table", { name: "Artículos de la lista y productos del kit" });
    expect(within(kit).getByRole("option", { name: "Cuaderno A (no disponible)" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Guardar kit" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Guardar datos" })).toBeInTheDocument();
  });

  it("muestra 'no existe' ante un 404", async () => {
    installFakeFetch({ [`GET ${OFFERS}/o1`]: problem(404, "NOT_FOUND"), [STORES]: json(200, []) });
    render(<OfferEditor offerId="o1" />);
    expect(await screen.findByRole("alert")).toHaveTextContent("Esta oferta no existe.");
  });
});
