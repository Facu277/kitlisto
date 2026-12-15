import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { installFakeFetch, json, problem } from "@/test/fake-fetch";
import { PublishedListView, PublishedLists } from "./PublishedLists";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const BASE = "/api/v1/bookstore/school-lists";
const SUMMARY = {
  versionId: "v2",
  listId: "l1",
  institutionName: "Escuela Ejemplo Norte (ficticia)",
  institutionSlug: "escuela-ejemplo-norte",
  year: 2027,
  level: "INICIAL",
  gradeName: "Sala de 4",
  division: null,
  versionNumber: 2,
  publishedAt: "2027-02-02T10:00:00Z",
  itemCount: 3,
};
const page = (items: unknown[]) => ({ items, page: 0, size: 20, totalElements: items.length, totalPages: items.length ? 1 : 0 });

describe("PublishedLists", () => {
  it("lista las versiones vigentes y filtra por ciclo e institución", async () => {
    const { calls } = installFakeFetch({
      [`GET ${BASE}?page=0&size=20`]: json(200, page([SUMMARY])),
      [`GET ${BASE}?year=2026&institution=escuela-ejemplo-norte&page=0&size=20`]: json(200, page([])),
    });
    const user = userEvent.setup();
    render(<PublishedLists />);

    expect(await screen.findByRole("link", { name: "Sala de 4 · 2027" })).toHaveAttribute("href", "/school-lists/v2");
    expect(screen.getByText(/Escuela Ejemplo Norte \(ficticia\) · Inicial · 3 artículos/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Editar|Guardar|Publicar/ })).not.toBeInTheDocument();

    await user.type(screen.getByLabelText("Ciclo lectivo"), "2026");
    await user.type(screen.getByLabelText("Institución (identificador)"), " Escuela-Ejemplo-Norte ");
    await user.click(screen.getByRole("button", { name: "Filtrar" }));

    expect(await screen.findByText("No hay listas publicadas con esos filtros.")).toBeInTheDocument();
    expect(calls).toHaveLength(2);
  });

  it("rechaza filtros inválidos sin llamar a la API", async () => {
    const { calls } = installFakeFetch({ [`GET ${BASE}?page=0&size=20`]: json(200, page([])) });
    const user = userEvent.setup();
    render(<PublishedLists />);

    await screen.findByText("No hay listas publicadas con esos filtros.");
    await user.type(screen.getByLabelText("Institución (identificador)"), "con espacios");
    await user.click(screen.getByRole("button", { name: "Filtrar" }));

    expect(screen.getByRole("alert")).toHaveTextContent("solo admite letras minúsculas");
    expect(calls).toHaveLength(1);
  });

  it("muestra un mensaje si la cuenta no tiene permiso (403)", async () => {
    installFakeFetch({ [`GET ${BASE}?page=0&size=20`]: problem(403, "FORBIDDEN") });
    render(<PublishedLists />);

    expect(await screen.findByText("No tenés permiso para ver las listas escolares.")).toBeInTheDocument();
  });
});

describe("PublishedListView", () => {
  it("marca una versión reemplazada y muestra sus artículos", async () => {
    installFakeFetch({
      [`GET ${BASE}/v1`]: json(200, {
        list: { ...SUMMARY, versionId: "v1", versionNumber: 1 },
        current: false,
        items: [{ position: 1, category: "ARTE", description: "Témperas x6", quantity: 1, mandatory: false, notes: null }],
      }),
    });
    render(<PublishedListView versionId="v1" />);

    expect(await screen.findByText(/Versión reemplazada/)).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "Témperas x6" })).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "Opcional" })).toBeInTheDocument();
  });

  it("una versión no disponible (404) muestra el mensaje", async () => {
    installFakeFetch({ [`GET ${BASE}/borrador`]: problem(404, "NOT_FOUND") });
    render(<PublishedListView versionId="borrador" />);

    expect(await screen.findByText("Esta lista no existe o ya no está disponible.")).toBeInTheDocument();
  });
});
