import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { CSRF, installFakeFetch, json, problem } from "@/test/fake-fetch";
import { AcademicStructure } from "./AcademicStructure";
import { SchoolListIndex } from "./SchoolListIndex";

const push = vi.fn();
const router = { replace: vi.fn(), push };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const ME = "/api/v1/institutions/me";
const EMPTY_PAGE = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };
const YEARS = [{ id: "y-2027", year: 2027, createdAt: "2026-12-01T00:00:00Z" }];
const GRADES = [{ id: "g-1", level: "PRIMARIO", name: "1.er grado", sortOrder: 1 }];

describe("SchoolListIndex", () => {
  beforeEach(() => push.mockReset());

  it("sin listas muestra el estado vacío y crea una lista nueva", async () => {
    const { calls } = installFakeFetch({
      [`GET ${ME}/lists?includeArchived=false&page=0&size=20`]: json(200, EMPTY_PAGE),
      [`GET ${ME}/academic-years`]: json(200, YEARS),
      [`GET ${ME}/grades`]: json(200, GRADES),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${ME}/lists`]: json(201, { list: { id: "nueva" }, draft: null, published: null, versions: [] }),
    });
    const user = userEvent.setup();
    render(<SchoolListIndex />);

    expect(await screen.findByText(/Todavía no hay listas/)).toBeInTheDocument();
    await user.type(await screen.findByLabelText("División o turno (opcional)"), "  A ");
    await user.click(screen.getByRole("button", { name: "Crear lista" }));

    expect(push).toHaveBeenCalledWith("/institution/lists/nueva");
    const post = calls.find((c) => c.method === "POST")!;
    expect(JSON.parse(post.init.body as string)).toEqual({ academicYearId: "y-2027", gradeId: "g-1", division: "A" });
  });

  it("si falta estructura académica indica dónde cargarla", async () => {
    installFakeFetch({
      [`GET ${ME}/lists?includeArchived=false&page=0&size=20`]: json(200, EMPTY_PAGE),
      [`GET ${ME}/academic-years`]: json(200, []),
      [`GET ${ME}/grades`]: json(200, GRADES),
    });
    render(<SchoolListIndex />);

    expect(await screen.findByRole("link", { name: "Ciclos y grados" })).toHaveAttribute("href", "/institution/structure");
    expect(screen.queryByRole("button", { name: "Crear lista" })).not.toBeInTheDocument();
  });

  it("una lista duplicada muestra el mensaje del backend sin navegar", async () => {
    installFakeFetch({
      [`GET ${ME}/lists?includeArchived=false&page=0&size=20`]: json(200, EMPTY_PAGE),
      [`GET ${ME}/academic-years`]: json(200, YEARS),
      [`GET ${ME}/grades`]: json(200, GRADES),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${ME}/lists`]: problem(409, "LIST_DUPLICATE"),
    });
    const user = userEvent.setup();
    render(<SchoolListIndex />);

    await user.click(await screen.findByRole("button", { name: "Crear lista" }));

    expect(await screen.findByText(/Ya existe una lista para ese ciclo/)).toBeInTheDocument();
    expect(push).not.toHaveBeenCalled();
  });

  it("lista las existentes con su estado y puede incluir archivadas", async () => {
    const list = {
      id: "l1",
      academicYearId: "y-2027",
      year: 2027,
      gradeId: "g-1",
      level: "PRIMARIO",
      gradeName: "1.er grado",
      division: null,
      status: "ACTIVE",
      publishedVersion: 2,
      draftVersion: 3,
      updatedAt: "2027-02-01T12:00:00Z",
    };
    const { calls } = installFakeFetch({
      [`GET ${ME}/lists?includeArchived=false&page=0&size=20`]: json(200, { ...EMPTY_PAGE, items: [list], totalElements: 1, totalPages: 1 }),
      [`GET ${ME}/lists?includeArchived=true&page=0&size=20`]: json(200, EMPTY_PAGE),
      [`GET ${ME}/academic-years`]: json(200, YEARS),
      [`GET ${ME}/grades`]: json(200, GRADES),
    });
    const user = userEvent.setup();
    render(<SchoolListIndex />);

    expect(await screen.findByRole("link", { name: "1.er grado · 2027" })).toHaveAttribute("href", "/institution/lists/l1");
    expect(screen.getByText("Vigente: v2 · Borrador: v3")).toBeInTheDocument();
    await user.click(screen.getByLabelText("Mostrar archivadas"));
    expect(await screen.findByText(/Todavía no hay listas/)).toBeInTheDocument();
    expect(calls.some((c) => c.url.includes("includeArchived=true"))).toBe(true);
  });
});

describe("AcademicStructure", () => {
  it("valida el año antes de enviar y crea un ciclo", async () => {
    let years = YEARS;
    const { calls } = installFakeFetch({
      [`GET ${ME}/academic-years`]: () => json(200, years),
      [`GET ${ME}/grades`]: json(200, GRADES),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${ME}/academic-years`]: () => {
        years = [...YEARS, { id: "y-2028", year: 2028, createdAt: "2026-12-02T00:00:00Z" }];
        return json(201, years[1]);
      },
    });
    const user = userEvent.setup();
    render(<AcademicStructure />);

    const input = await screen.findByLabelText("Año");
    await user.type(input, "1999");
    await user.click(screen.getByRole("button", { name: "Agregar ciclo" }));
    expect(screen.getByRole("alert")).toHaveTextContent("entre 2000 y 2100");
    expect(calls.filter((c) => c.method === "POST")).toHaveLength(0);

    await user.clear(input);
    await user.type(input, "2028");
    await user.click(screen.getByRole("button", { name: "Agregar ciclo" }));
    expect(await screen.findByText("2028")).toBeInTheDocument();
    expect(JSON.parse(calls.find((c) => c.method === "POST")!.init.body as string)).toEqual({ year: 2028 });
  });

  it("edita un grado enviando solo lo que cambió", async () => {
    const { calls } = installFakeFetch({
      [`GET ${ME}/academic-years`]: json(200, YEARS),
      [`GET ${ME}/grades`]: json(200, GRADES),
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`PATCH ${ME}/grades/g-1`]: json(200, { ...GRADES[0], name: "Primer grado" }),
    });
    const user = userEvent.setup();
    render(<AcademicStructure />);

    await user.click(await screen.findByRole("button", { name: "Editar 1.er grado" }));
    const name = screen.getByDisplayValue("1.er grado");
    await user.clear(name);
    await user.type(name, "Primer grado");
    await user.click(screen.getByRole("button", { name: "Guardar" }));

    await screen.findByRole("button", { name: "Editar 1.er grado" });
    expect(JSON.parse(calls.find((c) => c.method === "PATCH")!.init.body as string)).toEqual({ name: "Primer grado" });
  });
});
