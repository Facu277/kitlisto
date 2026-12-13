"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import { ApiError } from "@/lib/api";
import { formatPrice, listProducts, type PageResult, type Product } from "@/lib/catalog";

type State =
  | { kind: "loading" }
  | { kind: "ready"; result: PageResult<Product> }
  | { kind: "error"; message: string };

function errorMessage(error: unknown): string {
  if (error instanceof ApiError && error.status === 403) {
    return "No tenés permiso para ver el catálogo.";
  }
  return "No pudimos cargar el catálogo. Intentá de nuevo.";
}

/** Lista paginada de productos activos de la librería de la sesión (solo lectura). */
export function ProductList() {
  const router = useRouter();
  const [page, setPage] = useState(0);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listProducts(page)
      .then((result) => {
        if (active) setState({ kind: "ready", result });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) {
          router.replace("/login");
        } else {
          setState({ kind: "error", message: errorMessage(err) });
        }
      });
    return () => {
      active = false;
    };
  }, [page, attempt, router]);

  function goTo(next: number) {
    setState({ kind: "loading" });
    setPage(next);
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando productos…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert">
        <p className="mb-3 text-red-700">{state.message}</p>
        <button
          type="button"
          onClick={() => {
            setState({ kind: "loading" });
            setAttempt((n) => n + 1);
          }}
          className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100"
        >
          Reintentar
        </button>
      </div>
    );
  }

  const { items, page: current, totalPages, totalElements } = state.result;
  if (totalElements === 0) {
    return <p className="text-slate-600">Todavía no hay productos en el catálogo.</p>;
  }

  return (
    <div>
      <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
        <table className="min-w-full text-left text-sm">
          <caption className="sr-only">Productos activos del catálogo</caption>
          <thead className="bg-slate-100 text-slate-700">
            <tr>
              <th scope="col" className="px-4 py-2 font-medium">
                SKU
              </th>
              <th scope="col" className="px-4 py-2 font-medium">
                Producto
              </th>
              <th scope="col" className="px-4 py-2 text-right font-medium">
                Precio
              </th>
            </tr>
          </thead>
          <tbody>
            {items.map((product) => (
              <tr key={product.id} className="border-t border-slate-200">
                <td className="px-4 py-2 font-mono text-xs">{product.sku}</td>
                <td className="px-4 py-2">
                  <div className="font-medium">{product.name}</div>
                  {product.description && <div className="text-slate-600">{product.description}</div>}
                </td>
                <td className="px-4 py-2 text-right whitespace-nowrap">
                  {formatPrice(product.price, product.currency)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <nav aria-label="Paginación" className="mt-4 flex items-center justify-between text-sm">
        <button
          type="button"
          onClick={() => goTo(current - 1)}
          disabled={current <= 0}
          className="rounded-md border border-slate-300 px-3 py-1 hover:bg-slate-100 disabled:opacity-50"
        >
          Anterior
        </button>
        <span>
          Página {current + 1} de {Math.max(totalPages, 1)}
        </span>
        <button
          type="button"
          onClick={() => goTo(current + 1)}
          disabled={current + 1 >= totalPages}
          className="rounded-md border border-slate-300 px-3 py-1 hover:bg-slate-100 disabled:opacity-50"
        >
          Siguiente
        </button>
      </nav>
    </div>
  );
}
