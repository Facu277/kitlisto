import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Me } from "@/lib/session";
import type { ListVersion, SchoolListDetail } from "@/lib/school-lists";
import { CSRF, institutionMe, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { SchoolListEditor } from "./SchoolListEditor";

let me: Me = institutionMe() as Me;
vi.mock("./SessionGate", () => ({ useSession: () => me }));
const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const LIST_ID = "00000000-0000-4000-8000-0000000000b1";
const BASE = `/api/v1/institutions/me/lists/${LIST_ID}`;

const SUMMARY = {
  id: LIST_ID,
  academicYearId: "y",
  year: 2027,
  gradeId: "g",
  level: "PRIMARIO",
  gradeName: "1.er grado",
  division: "A",
  status: "ACTIVE",
  publishedVersion: null,
  draftVersion: 1,
  updatedAt: "2027-02-01T12:00:00Z",
} as const;

function draft(revision: number, descriptions: string[], number = 1): ListVersion {
  return {
    id: `draft-${number}`,
    number,
    status: "DRAFT",
    revision,
    publishedAt: null,
    items: descriptions.map((description, i) => ({
      position: i + 1,
      category: "CUADERNOS",
      description,
      quantity: 1,
      mandatory: true,
      notes: null,
    })),
  };
}

function detail(d: ListVersion | null, published: ListVersion | null = null): SchoolListDetail {
  return {
    list: { ...SUMMARY, publishedVersion: published?.number ?? null, draftVersion: d?.number ?? null },
    draft: d,
    published,
    versions: [d, published].filter((v): v is ListVersion => v !== null).map((v) => ({
      id: v.id,
      number: v.number,
      status: v.status,
      publishedAt: v.publishedAt,
    })),
  };
}

function bodyOf(calls: { method: string; init: RequestInit }[], method: string) {
  const call = calls.find((c) => c.method === method);
  return JSON.parse(call!.init.body as string) as Record<string, unknown>;
}

describe("SchoolListEditor", () => {
  beforeEach(() => {
    me = institutionMe() as Me;
    vi.spyOn(window, "confirm").mockReturnValue(true);
  });
  afterEach(() => {
    vi.restoreAllMocks();
  });

  it("muestra el aviso de datos de alumnos y guarda el borrador con la revisión cargada", async () => {
    const { calls } = installFakeFetch({
      [`GET ${BASE}`]: json(200, detail(draft(4, ["Cuaderno A"]))),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${BASE}/draft/items`]: json(200, draft(5, ["Cuaderno A", "Lápiz negro"])),
    });
    const user = userEvent.setup();
    render(<SchoolListEditor listId={LIST_ID} />);

    expect(await screen.findByText(/No incluyas nombres ni otros datos de alumnos/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Guardar borrador" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Agregar artículo" }));
    const second = screen.getByRole("listitem", { name: "Artículo 2" });
    await user.type(within(second).getByLabelText("Descripción"), "Lápiz negro");
    await user.clear(within(second).getByLabelText("Cantidad"));
    await user.type(within(second).getByLabelText("Cantidad"), "3");
    expect(screen.getByText("Cambios sin guardar")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Publicar versión 1" })).toBeDisabled();

    await user.click(screen.getByRole("button", { name: "Guardar borrador" }));

    expect(await screen.findByText("Borrador guardado.")).toBeInTheDocument();
    const body = bodyOf(calls, "PUT");
    expect(body.revision).toBe(4);
    expect(body.items).toEqual([
      { category: "CUADERNOS", description: "Cuaderno A", quantity: 1, mandatory: true, notes: null },
      { category: "OTROS", description: "Lápiz negro", quantity: 3, mandatory: true, notes: null },
    ]);
    expect(JSON.stringify(body)).not.toMatch(/tenant|institution/i);
  });

  it("no envía nada si hay artículos inválidos y marca el error", async () => {
    const { calls } = installFakeFetch({ [`GET ${BASE}`]: json(200, detail(draft(0, []))) });
    const user = userEvent.setup();
    render(<SchoolListEditor listId={LIST_ID} />);

    await user.click(await screen.findByRole("button", { name: "Agregar artículo" }));
    await user.click(screen.getByRole("button", { name: "Guardar borrador" }));

    expect(screen.getByRole("alert")).toHaveTextContent("Revisá los artículos marcados.");
    expect(screen.getByText("Escribí una descripción.")).toBeInTheDocument();
    expect(calls.filter((c) => c.method !== "GET")).toHaveLength(0);
  });

  it("ante REVISION_CONFLICT conserva lo escrito y ofrece recargar", async () => {
    let version = draft(1, ["Original"]);
    installFakeFetch({
      [`GET ${BASE}`]: () => json(200, detail(version)),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PUT ${BASE}/draft/items`]: problem(409, "REVISION_CONFLICT"),
    });
    const user = userEvent.setup();
    render(<SchoolListEditor listId={LIST_ID} />);

    const description = within(await screen.findByRole("listitem", { name: "Artículo 1" })).getByLabelText("Descripción");
    await user.clear(description);
    await user.type(description, "Mi cambio");
    await user.click(screen.getByRole("button", { name: "Guardar borrador" }));

    expect(await screen.findByText(/La lista cambió desde que la abriste/)).toBeInTheDocument();
    expect(screen.getByDisplayValue("Mi cambio")).toBeInTheDocument();

    version = draft(2, ["Cambio de otra pestaña"]);
    await user.click(screen.getByRole("button", { name: "Recargar la lista" }));
    expect(window.confirm).toHaveBeenCalled();
    expect(await screen.findByDisplayValue("Cambio de otra pestaña")).toBeInTheDocument();
  });

  it("publica con la revisión del borrador y muestra la versión vigente", async () => {
    const published: ListVersion = { ...draft(2, ["Cuaderno"]), id: "v1", status: "PUBLISHED", publishedAt: "2027-02-02T10:00:00Z" };
    const { calls } = installFakeFetch({
      [`GET ${BASE}`]: json(200, detail(draft(2, ["Cuaderno"]))),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${BASE}/publish`]: json(200, detail(null, published)),
    });
    const user = userEvent.setup();
    render(<SchoolListEditor listId={LIST_ID} />);

    await user.click(await screen.findByRole("button", { name: "Publicar versión 1" }));

    expect(await screen.findByText("Versión 1 publicada.")).toBeInTheDocument();
    expect(bodyOf(calls, "POST")).toEqual({ revision: 2 });
    expect(screen.getByRole("heading", { name: "Versión vigente 1" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Crear nueva versión" })).toBeEnabled();
  });

  it("si la institución no está verificada no deja publicar y lo explica", async () => {
    me = institutionMe("PENDING") as Me;
    installFakeFetch({ [`GET ${BASE}`]: json(200, detail(draft(1, ["Cuaderno"]))) });
    render(<SchoolListEditor listId={LIST_ID} />);

    expect(await screen.findByRole("button", { name: "Publicar versión 1" })).toBeDisabled();
    expect(screen.getByText(/todavía no está verificada/)).toBeInTheDocument();
  });

  it("cancelar la confirmación de archivado no llama al backend", async () => {
    vi.mocked(window.confirm).mockReturnValue(false);
    const { calls } = installFakeFetch({ [`GET ${BASE}`]: json(200, detail(draft(0, []))) });
    const user = userEvent.setup();
    render(<SchoolListEditor listId={LIST_ID} />);

    await user.click(await screen.findByRole("button", { name: "Archivar lista" }));

    expect(calls.filter((c) => c.method === "POST")).toHaveLength(0);
  });

  it("una lista inexistente (404) muestra un mensaje y el enlace de vuelta", async () => {
    installFakeFetch({ [`GET ${BASE}`]: problem(404, "NOT_FOUND") });
    render(<SchoolListEditor listId={LIST_ID} />);

    expect(await screen.findByText("No encontramos esta lista.")).toBeInTheDocument();
    await waitFor(() => expect(router.replace).not.toHaveBeenCalled());
  });
});
