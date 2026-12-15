import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { parseCompareIds, type OfferCard, type PublicList, type PublicOfferDetail } from "@/lib/marketplace";
import { installFakeFetch, json, problem } from "@/test/fake-fetch";
import { InstitutionSearch, ListOffers, OfferCompare, PublicOffer } from "./Marketplace";

const M = "/api/v1/marketplace";

const LIST: PublicList = {
  versionId: "v1",
  institutionName: "Escuela Ejemplo Norte",
  institutionSlug: "escuela-ejemplo-norte",
  year: 2027,
  level: "INICIAL",
  gradeName: "Sala de 4",
  division: null,
  versionNumber: 1,
  publishedAt: "2026-12-01T00:00:00Z",
  itemCount: 2,
  offerCount: 2,
};

function card(id: string, overrides: Partial<OfferCard> = {}): OfferCard {
  return {
    id,
    title: `Kit ${id}`,
    seller: { name: `Librería ${id}`, slug: `libreria-${id}` },
    price: "20000.00",
    currency: "ARS",
    deposit: null,
    payAtStore: true,
    payOnline: false,
    available: true,
    validUntil: "2027-03-31",
    mandatoryCovered: 1,
    mandatoryTotal: 1,
    optionalCovered: 0,
    optionalTotal: 1,
    pickupCities: ["Ciudad Ejemplo"],
    ...overrides,
  };
}

function detail(id: string, overrides: Partial<PublicOfferDetail> = {}): PublicOfferDetail {
  return {
    offer: card(id),
    description: null,
    validFrom: null,
    publishedAt: "2026-12-10T00:00:00Z",
    list: LIST,
    stores: [
      {
        id: "s1",
        name: "Sucursal Centro",
        addressLine: "Calle Ficticia 123",
        city: "Ciudad Ejemplo",
        province: "JUJUY",
        pickupNotes: null,
      },
    ],
    items: [
      {
        position: 1,
        category: "CUADERNOS",
        description: "Cuaderno ficticio",
        requestedQuantity: 2,
        mandatory: true,
        notes: null,
        product: {
          name: "Cuaderno A",
          brand: "Marca Ficticia",
          quantity: 2,
          substitutes: [{ name: "Cuaderno B", brand: null }],
        },
      },
      {
        position: 2,
        category: "ARTE",
        description: "Témperas ficticias",
        requestedQuantity: 1,
        mandatory: false,
        notes: null,
        product: null,
      },
    ],
    ...overrides,
  };
}

const search = (offers: OfferCard[]) => ({
  list: LIST,
  offers,
  facets: { sellers: [{ name: "Librería a", slug: "libreria-a" }], cities: ["Ciudad Ejemplo"] },
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("parseCompareIds", () => {
  it("se queda con hasta 3 ids válidos y sin repetir", () => {
    const a = "11111111-1111-1111-1111-111111111111";
    const b = "22222222-2222-2222-2222-222222222222";
    const c = "33333333-3333-3333-3333-333333333333";
    const d = "44444444-4444-4444-4444-444444444444";
    expect(parseCompareIds(`${a},${a},x,${b},${c},${d}`)).toEqual([a, b, c]);
    expect(parseCompareIds(undefined)).toEqual([]);
  });
});

describe("InstitutionSearch", () => {
  it("busca por nombre y enlaza a la institución", async () => {
    const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: 1 });
    const { calls } = installFakeFetch({
      [`GET ${M}/institutions?page=0&size=20`]: json(200, page([])),
      [`GET ${M}/institutions?page=0&size=20&q=norte`]: json(
        200,
        page([{ slug: "escuela-ejemplo-norte", name: "Escuela Ejemplo Norte", listCount: 1 }]),
      ),
    });
    render(<InstitutionSearch />);
    expect(await screen.findByText("No encontramos instituciones con ofertas publicadas.")).toBeInTheDocument();

    await userEvent.type(screen.getByLabelText("Institución"), "norte");
    await userEvent.click(screen.getByRole("button", { name: "Buscar" }));
    expect(await screen.findByRole("link", { name: "Escuela Ejemplo Norte" })).toHaveAttribute(
      "href",
      "/kits/institucion/escuela-ejemplo-norte",
    );
    expect(calls).toHaveLength(2);
  });
});

describe("ListOffers", () => {
  it("muestra las ofertas, marca las sin stock y filtra", async () => {
    const { calls } = installFakeFetch({
      [`GET ${M}/offers?listVersionId=v1`]: json(200, search([card("a"), card("b", { available: false })])),
      [`GET ${M}/offers?listVersionId=v1&payment=DEPOSIT`]: json(200, search([])),
    });
    render(<ListOffers versionId="v1" />);

    expect(await screen.findByRole("heading", { name: "Inicial · Sala de 4 · 2027" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Kit a" })).toHaveAttribute("href", "/kits/oferta/a");
    expect(screen.getByText("Sin stock")).toBeInTheDocument();
    expect(screen.getAllByText("Trae el artículo obligatorio y 0 de 1 opcionales")).toHaveLength(2);

    // Los filtros están plegados hasta que se abren.
    await userEvent.click(screen.getByText("Filtrar ofertas", { selector: "summary" }));
    await userEvent.selectOptions(screen.getByLabelText("Forma de cobro"), "DEPOSIT");
    expect(await screen.findByText(/No hay ofertas publicadas para esta lista/)).toBeInTheDocument();
    expect(calls.map((c) => c.url)).toContain(`${M}/offers?listVersionId=v1&payment=DEPOSIT`);
  });

  it("deja comparar hasta 3 ofertas", async () => {
    installFakeFetch({
      [`GET ${M}/offers?listVersionId=v1`]: json(200, search([card("a"), card("b"), card("c"), card("d")])),
    });
    render(<ListOffers versionId="v1" />);

    await userEvent.click(await screen.findByRole("checkbox", { name: "Comparar Kit a" }));
    expect(screen.queryByRole("link", { name: /Comparar \(/ })).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("checkbox", { name: "Comparar Kit b" }));
    await userEvent.click(screen.getByRole("checkbox", { name: "Comparar Kit c" }));
    expect(screen.getByRole("checkbox", { name: "Comparar Kit d" })).toBeDisabled();
    expect(screen.getByRole("link", { name: "Comparar (3)" })).toHaveAttribute("href", "/kits/comparar?ids=a,b,c");
  });

  it("explica si la lista no existe", async () => {
    installFakeFetch({ [`GET ${M}/offers?listVersionId=v1`]: problem(404, "NOT_FOUND") });
    render(<ListOffers versionId="v1" />);
    expect(await screen.findByRole("alert")).toHaveTextContent("no tiene una versión vigente");
  });
});

describe("PublicOffer", () => {
  it("muestra vendedor, kit con sustitutos y sucursales", async () => {
    installFakeFetch({
      [`GET ${M}/offers/a`]: json(
        200,
        detail("a", { offer: card("a", { deposit: { type: "PERCENT", value: "20.00" }, payOnline: true }) }),
      ),
    });
    render(<PublicOffer offerId="a" />);

    expect(await screen.findByRole("heading", { name: "Kit a" })).toBeInTheDocument();
    expect(screen.getByText(/La librería es la vendedora/)).toHaveTextContent("Vende: Librería a.");
    expect(screen.getByText("Pago en el local · Seña 20% · Pago online")).toBeInTheDocument();
    const kit = screen.getByRole("region", { name: "Qué incluye el kit" });
    expect(within(kit).getByText("Cuaderno A").closest("p")).toHaveTextContent("Cuaderno A Marca Ficticia× 2");
    // El formulario de reserva se abre recién al pedirlo: una sola acción principal.
    expect(screen.queryByLabelText("Nombre y apellido")).not.toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "Reservar este kit" }));
    expect(screen.getByLabelText("Nombre y apellido")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reservar este kit" })).not.toBeInTheDocument();
    expect(within(kit).getByText("Puede reemplazarse por: Cuaderno B")).toBeInTheDocument();
    expect(within(kit).getByText("No incluido")).toBeInTheDocument();
    expect(screen.getByText("Calle Ficticia 123, Ciudad Ejemplo, Jujuy")).toBeInTheDocument();
  });

  it("avisa si la oferta ya no está publicada", async () => {
    installFakeFetch({ [`GET ${M}/offers/a`]: problem(404, "NOT_FOUND") });
    render(<PublicOffer offerId="a" />);
    expect(await screen.findByRole("alert")).toHaveTextContent("ya no está publicada");
  });
});

describe("OfferCompare", () => {
  it("compara lado a lado y avisa las que ya no están", async () => {
    installFakeFetch({
      [`GET ${M}/offers/a`]: json(200, detail("a")),
      [`GET ${M}/offers/b`]: json(200, detail("b", { offer: card("b", { price: "18000.00", available: false }) })),
      [`GET ${M}/offers/c`]: problem(404, "NOT_FOUND"),
    });
    render(<OfferCompare ids={["a", "b", "c"]} />);

    const table = await screen.findByRole("table", { name: "Comparación de ofertas" });
    const price = within(table).getByRole("row", { name: /Precio/ });
    expect(price).toHaveTextContent("$ 20.000,00");
    expect(price).toHaveTextContent("$ 18.000,00");
    expect(within(table).getByRole("row", { name: /Disponibilidad/ })).toHaveTextContent("Sin stock");
    expect(within(table).getByRole("row", { name: /Témperas ficticias/ })).toHaveTextContent("No incluido");
    expect(screen.getByRole("status")).toHaveTextContent("Una oferta elegida ya no está publicada");
  });

  it("pide al menos 2 ofertas", () => {
    render(<OfferCompare ids={["a"]} />);
    expect(screen.getByRole("alert")).toHaveTextContent("Elegí entre 2 y 3 ofertas");
  });
});
