import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ApiError } from "@/lib/api";
import { reportFromError, type ImportReport } from "@/lib/catalogImport";
import { CSRF, installFakeFetch, json } from "@/test/fake-fetch";
import { CatalogImport } from "./CatalogImport";
import { ProductList } from "./ProductList";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ usePathname: () => "/", useRouter: () => router }));

const IMPORTS = "/api/v1/bookstore/catalog/imports";
const CSV_TEXT = "sku;nombre;precio\nCUA-001;Cuaderno sintético;2500,00\nLAP-HB;Lápiz;350\n";

function report(overrides: Partial<ImportReport> = {}): ImportReport {
  return {
    totalRows: 2,
    toCreate: 1,
    toUpdate: 1,
    unchanged: 0,
    applied: false,
    rows: [
      { line: 2, sku: "CUA-001", action: "CREATE", changedFields: [] },
      { line: 3, sku: "LAP-HB", action: "UPDATE", changedFields: ["name", "price"] },
    ],
    errors: [],
    errorCount: 0,
    ...overrides,
  };
}

const WITH_ERRORS = report({
  toCreate: 0,
  toUpdate: 0,
  rows: [],
  errors: [
    { line: 2, column: "precio", code: "INVALID_PRICE", message: "Precio inválido." },
    { line: 3, column: "sku", code: "DUPLICATE_SKU", message: "El SKU aparece más de una vez en el archivo." },
  ],
  errorCount: 250,
});

function csvFile(text = CSV_TEXT, name = "catalogo.csv") {
  return new File([text], name, { type: "text/csv" });
}

async function chooseFile(file: File) {
  await userEvent.upload(screen.getByLabelText("Archivo CSV"), file);
}

describe("CatalogImport", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
  });

  it("previsualiza, muestra los cambios y confirma enviando los bytes del archivo con CSRF", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${IMPORTS}/preview`]: json(200, report()),
      [`POST ${IMPORTS}`]: json(200, report({ applied: true })),
    });
    render(<CatalogImport />);

    const confirm = screen.getByRole("button", { name: "Confirmar importación" });
    expect(screen.getByRole("button", { name: "Previsualizar" })).toBeDisabled();
    await chooseFile(csvFile());
    await userEvent.click(screen.getByRole("button", { name: "Previsualizar" }));

    expect(await screen.findByText(/2 filas: 1 productos nuevos, 1 actualizados y 0 sin cambios/)).toBeInTheDocument();
    const changes = screen.getByRole("table", { name: "Cambios a importar" });
    expect(within(changes).getByRole("cell", { name: "LAP-HB" })).toBeInTheDocument();
    expect(within(changes).getByRole("cell", { name: "nombre, precio" })).toBeInTheDocument();
    expect(within(changes).getByRole("cell", { name: "Nuevo" })).toBeInTheDocument();

    const preview = calls.find((c) => c.url === `${IMPORTS}/preview`)!;
    const headers = preview.init.headers as Record<string, string>;
    expect(headers["Content-Type"]).toBe("text/csv; charset=utf-8");
    expect(headers[CSRF.headerName]).toBe(CSRF.token);
    expect(new TextDecoder().decode(preview.init.body as ArrayBuffer)).toBe(CSV_TEXT);

    expect(confirm).toBeEnabled();
    await userEvent.click(confirm);
    expect(await screen.findByText(/Importación completada: 1 productos nuevos, 1 actualizados/)).toBeInTheDocument();
    expect(new TextDecoder().decode(calls.find((c) => c.url === IMPORTS)!.init.body as ArrayBuffer)).toBe(CSV_TEXT);
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(confirm).toBeDisabled();
  });

  it("con errores muestra fila, columna y problema, y no permite confirmar", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${IMPORTS}/preview`]: json(200, WITH_ERRORS),
    });
    render(<CatalogImport />);
    await chooseFile(csvFile());
    await userEvent.click(screen.getByRole("button", { name: "Previsualizar" }));

    const errors = await screen.findByRole("table", { name: "Errores del archivo" });
    expect(within(errors).getByRole("row", { name: "2 precio Precio inválido." })).toBeInTheDocument();
    expect(screen.getByText("Y 248 errores más.")).toBeInTheDocument();
    expect(screen.getByText(/Hay 250 errores/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirmar importación" })).toBeDisabled();
  });

  it("si al confirmar el backend rechaza (422) muestra el nuevo reporte y avisa que no se guardó nada", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${IMPORTS}/preview`]: json(200, report()),
      [`POST ${IMPORTS}`]: json(
        422,
        { status: 422, code: "IMPORT_INVALID", report: WITH_ERRORS },
        "application/problem+json",
      ),
    });
    render(<CatalogImport />);
    await chooseFile(csvFile());
    await userEvent.click(screen.getByRole("button", { name: "Previsualizar" }));
    await userEvent.click(await screen.findByRole("button", { name: "Confirmar importación" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("no se guardó nada");
    expect(screen.getByRole("table", { name: "Errores del archivo" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirmar importación" })).toBeDisabled();
  });

  it("rechaza en el navegador un archivo de más de 1 MiB sin enviarlo", async () => {
    const { calls } = installFakeFetch({});
    render(<CatalogImport />);
    await chooseFile(csvFile("x".repeat(1024 * 1024 + 1)));

    expect(screen.getByRole("alert")).toHaveTextContent("1 MiB");
    expect(screen.getByRole("button", { name: "Previsualizar" })).toBeDisabled();
    expect(calls).toHaveLength(0);
  });

  it("elegir otro archivo descarta la vista previa anterior", async () => {
    installFakeFetch({
      "GET /api/v1/auth/csrf": json(200, CSRF),
      [`POST ${IMPORTS}/preview`]: json(200, report()),
    });
    render(<CatalogImport />);
    await chooseFile(csvFile());
    await userEvent.click(screen.getByRole("button", { name: "Previsualizar" }));
    await screen.findByRole("table", { name: "Cambios a importar" });

    await chooseFile(csvFile("sku,nombre,precio\nOTRO,Otro,1\n", "otro.csv"));
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Confirmar importación" })).toBeDisabled();
  });

  it("descarga una plantilla CSV con datos ficticios", async () => {
    const createObjectURL = vi.fn<(blob: Blob) => string>(() => "blob:plantilla");
    vi.stubGlobal("URL", Object.assign(URL, { createObjectURL, revokeObjectURL: vi.fn() }));
    const click = vi.spyOn(HTMLAnchorElement.prototype, "click").mockImplementation(() => {});
    render(<CatalogImport />);

    await userEvent.click(screen.getByRole("button", { name: "Descargar plantilla" }));
    expect(click).toHaveBeenCalledOnce();
    const blob = createObjectURL.mock.calls[0]![0];
    const text = await blob.text();
    expect(text).toContain("sku;nombre;descripcion;categoria;marca;precio");
    expect(text).toContain("Marca Ficticia");
  });
});

describe("reportFromError", () => {
  it("solo devuelve el reporte de un rechazo 422 con reporte", () => {
    expect(reportFromError(new ApiError(422, "IMPORT_INVALID", { report: WITH_ERRORS }))).toEqual(WITH_ERRORS);
    expect(reportFromError(new ApiError(422, "IMPORT_INVALID", { report: "x" }))).toBeNull();
    expect(reportFromError(new ApiError(409, "SKU_DUPLICATE", { report: WITH_ERRORS }))).toBeNull();
    expect(reportFromError(new Error("x"))).toBeNull();
  });
});

describe("enlace de importación en el catálogo", () => {
  afterEach(() => vi.unstubAllGlobals());
  const empty = { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 };

  it("solo lo ve el propietario", async () => {
    installFakeFetch({ "GET /api/v1/bookstore/catalog/products?page=0&size=20": json(200, empty) });
    const { unmount } = render(<ProductList canEdit />);
    expect(await screen.findByRole("link", { name: "Importar CSV" })).toHaveAttribute("href", "/catalog/import");
    unmount();

    render(<ProductList />);
    await screen.findByText("Todavía no hay productos en el catálogo.");
    expect(screen.queryByRole("link", { name: "Importar CSV" })).not.toBeInTheDocument();
  });
});
