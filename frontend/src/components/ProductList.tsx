"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import {
  archiveProduct,
  formatPrice,
  listProducts,
  type PageResult,
  type Product,
  type ProductFilters,
} from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import { CATEGORIES, CATEGORY_LABELS, type ItemCategory } from "@/lib/school-lists";
import { ProductForm } from "./ProductForm";

type State =
  | { kind: "loading" }
  | { kind: "ready"; result: PageResult<Product> }
  | { kind: "error"; message: string };

type Editor = { mode: "closed" } | { mode: "create" } | { mode: "edit"; product: Product };

function loadErrorMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) {
    return "No tenés permiso para ver el catálogo.";
  }
  return "No pudimos cargar el catálogo. Intentá de nuevo.";
}

const INPUT = "rounded-md border border-slate-300 px-3 py-2";

/**
 * Catálogo paginado de la librería de la sesión, con búsqueda y filtros. Con {@code canEdit} (OWNER) permite crear,
 * editar y archivar; el backend rechaza igual cualquier escritura de otro rol.
 */
export function ProductList({ canEdit = false }: { canEdit?: boolean }) {
  const router = useRouter();
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState<ProductFilters>({});
  const [query, setQuery] = useState("");
  const [category, setCategory] = useState<ItemCategory | "">("");
  const [status, setStatus] = useState<"ACTIVE" | "ARCHIVED">("ACTIVE");
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ kind: "loading" });
  const [editor, setEditor] = useState<Editor>({ mode: "closed" });
  const [notice, setNotice] = useState<{ tone: "error" | "success"; text: string } | null>(null);

  useEffect(() => {
    let active = true;
    listProducts(page, filters)
      .then((result) => {
        if (active) setState({ kind: "ready", result });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) {
          router.replace("/login");
        } else {
          setState({ kind: "error", message: loadErrorMessage(err) });
        }
      });
    return () => {
      active = false;
    };
  }, [page, filters, attempt, router]);

  function reload() {
    setState({ kind: "loading" });
    setAttempt((n) => n + 1);
  }

  function goTo(next: number) {
    setState({ kind: "loading" });
    setPage(next);
  }

  function onFilter(event: FormEvent) {
    event.preventDefault();
    setState({ kind: "loading" });
    setPage(0);
    setFilters({ q: query.trim() || undefined, category: category || undefined, status });
  }

  async function onArchive(product: Product) {
    if (!window.confirm(`¿Archivar "${product.name}"? Dejará de estar disponible para nuevos kits.`)) return;
    setNotice(null);
    try {
      await archiveProduct(product.id);
      setNotice({ tone: "success", text: `"${product.name}" quedó archivado.` });
      reload();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        router.replace("/login");
        return;
      }
      setNotice({ tone: "error", text: errorMessage(err, "No pudimos archivar el producto.") });
    }
  }

  const filtered = Boolean(filters.q || filters.category || (filters.status && filters.status !== "ACTIVE"));

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end justify-between gap-3">
        <form onSubmit={onFilter} aria-label="Filtros del catálogo" className="flex flex-wrap items-end gap-2">
          <label className="flex flex-col text-sm">
            Buscar
            <input
              type="search"
              value={query}
              maxLength={100}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Nombre o SKU"
              className={INPUT}
            />
          </label>
          <label className="flex flex-col text-sm">
            Categoría
            <select value={category} onChange={(e) => setCategory(e.target.value as ItemCategory | "")} className={INPUT}>
              <option value="">Todas</option>
              {CATEGORIES.map((c) => (
                <option key={c} value={c}>
                  {CATEGORY_LABELS[c]}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col text-sm">
            Estado
            <select value={status} onChange={(e) => setStatus(e.target.value as "ACTIVE" | "ARCHIVED")} className={INPUT}>
              <option value="ACTIVE">Activos</option>
              <option value="ARCHIVED">Archivados</option>
            </select>
          </label>
          <button type="submit" className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100">
            Filtrar
          </button>
        </form>
        {canEdit && editor.mode === "closed" && (
          <div className="flex flex-wrap gap-2">
            <Link href="/catalog/import" className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100">
              Importar CSV
            </Link>
            <button
              type="button"
              onClick={() => {
                setNotice(null);
                setEditor({ mode: "create" });
              }}
              className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800"
            >
              Nuevo producto
            </button>
          </div>
        )}
      </div>

      {canEdit && editor.mode !== "closed" && (
        <ProductForm
          key={editor.mode === "edit" ? editor.product.id : "new"}
          product={editor.mode === "edit" ? editor.product : undefined}
          onCancel={() => setEditor({ mode: "closed" })}
          onSaved={(saved) => {
            setNotice({
              tone: "success",
              text: editor.mode === "edit" ? `Guardamos los cambios de "${saved.name}".` : `Creamos "${saved.name}".`,
            });
            setEditor({ mode: "closed" });
            reload();
          }}
        />
      )}

      {notice && (
        <p
          role={notice.tone === "error" ? "alert" : "status"}
          className={notice.tone === "error" ? "text-red-700" : "text-emerald-800"}
        >
          {notice.text}
        </p>
      )}

      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando productos…
        </p>
      )}
      {state.kind === "error" && (
        <div role="alert">
          <p className="mb-3 text-red-700">{state.message}</p>
          <button type="button" onClick={reload} className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100">
            Reintentar
          </button>
        </div>
      )}
      {state.kind === "ready" && state.result.totalElements === 0 && (
        <p className="text-slate-600">
          {filtered ? "No hay productos que coincidan con los filtros." : "Todavía no hay productos en el catálogo."}
        </p>
      )}
      {state.kind === "ready" && state.result.totalElements > 0 && (
        <div>
          <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
            <table className="min-w-full text-left text-sm">
              <caption className="sr-only">Productos del catálogo</caption>
              <thead className="bg-slate-100 text-slate-700">
                <tr>
                  <th scope="col" className="px-4 py-2 font-medium">
                    SKU
                  </th>
                  <th scope="col" className="px-4 py-2 font-medium">
                    Producto
                  </th>
                  <th scope="col" className="px-4 py-2 font-medium">
                    Categoría
                  </th>
                  <th scope="col" className="px-4 py-2 text-right font-medium">
                    Precio
                  </th>
                  {canEdit && (
                    <th scope="col" className="px-4 py-2 font-medium">
                      <span className="sr-only">Acciones</span>
                    </th>
                  )}
                </tr>
              </thead>
              <tbody>
                {state.result.items.map((product) => (
                  <tr key={product.id} className="border-t border-slate-200 align-top">
                    <td className="px-4 py-2 font-mono text-xs">{product.sku}</td>
                    <td className="px-4 py-2">
                      <div className="font-medium">{product.name}</div>
                      {product.brand && <div className="text-slate-500">{product.brand}</div>}
                      {product.description && <div className="text-slate-600">{product.description}</div>}
                    </td>
                    <td className="px-4 py-2">{CATEGORY_LABELS[product.category] ?? product.category}</td>
                    <td className="px-4 py-2 text-right whitespace-nowrap">{formatPrice(product.price, product.currency)}</td>
                    {canEdit && (
                      <td className="px-4 py-2 whitespace-nowrap">
                        {product.status === "ACTIVE" && (
                          <span className="flex gap-3">
                            <button
                              type="button"
                              onClick={() => {
                                setNotice(null);
                                setEditor({ mode: "edit", product });
                              }}
                              className="text-sky-700 hover:underline"
                            >
                              Editar <span className="sr-only">{product.name}</span>
                            </button>
                            <button type="button" onClick={() => onArchive(product)} className="text-red-700 hover:underline">
                              Archivar <span className="sr-only">{product.name}</span>
                            </button>
                          </span>
                        )}
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <nav aria-label="Paginación" className="mt-4 flex items-center justify-between text-sm">
            <button
              type="button"
              onClick={() => goTo(state.result.page - 1)}
              disabled={state.result.page <= 0}
              className="rounded-md border border-slate-300 px-3 py-1 hover:bg-slate-100 disabled:opacity-50"
            >
              Anterior
            </button>
            <span>
              Página {state.result.page + 1} de {Math.max(state.result.totalPages, 1)}
            </span>
            <button
              type="button"
              onClick={() => goTo(state.result.page + 1)}
              disabled={state.result.page + 1 >= state.result.totalPages}
              className="rounded-md border border-slate-300 px-3 py-1 hover:bg-slate-100 disabled:opacity-50"
            >
              Siguiente
            </button>
          </nav>
        </div>
      )}
    </div>
  );
}
