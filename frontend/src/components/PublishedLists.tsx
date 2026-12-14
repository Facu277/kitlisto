"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { LEVEL_LABELS, YEAR_MAX, YEAR_MIN } from "@/lib/academics";
import type { PageResult } from "@/lib/catalog";
import {
  formatDate,
  getPublished,
  listPublished,
  listTitle,
  type PublishedFilters,
  type PublishedListDetail,
  type PublishedListSummary,
} from "@/lib/school-lists";
import { ItemsTable } from "./ItemsTable";
import { Pagination } from "./Pagination";

type State =
  | { kind: "loading" }
  | { kind: "ready"; result: PageResult<PublishedListSummary> }
  | { kind: "error"; message: string };

const SLUG = /^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$/;
const INPUT = "rounded-md border border-slate-300 px-3 py-2";

/** Listas vigentes de instituciones verificadas, visibles para la librería (solo lectura). */
export function PublishedLists() {
  const router = useRouter();
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState<PublishedFilters>({});
  const [yearInput, setYearInput] = useState("");
  const [institutionInput, setInstitutionInput] = useState("");
  const [filterError, setFilterError] = useState<string | null>(null);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listPublished(page, filters)
      .then((result) => {
        if (active) setState({ kind: "ready", result });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else
          setState({
            kind: "error",
            message:
              err instanceof ApiError && err.status === 403
                ? "No tenés permiso para ver las listas escolares."
                : "No pudimos cargar las listas. Intentá de nuevo.",
          });
      });
    return () => {
      active = false;
    };
  }, [page, filters, attempt, router]);

  function onFilter(event: FormEvent) {
    event.preventDefault();
    const next: PublishedFilters = {};
    const year = yearInput.trim();
    if (year) {
      const n = /^\d{4}$/.test(year) ? Number(year) : NaN;
      if (!(n >= YEAR_MIN && n <= YEAR_MAX)) {
        setFilterError(`El ciclo debe ser un año entre ${YEAR_MIN} y ${YEAR_MAX}.`);
        return;
      }
      next.year = n;
    }
    const institution = institutionInput.trim().toLowerCase();
    if (institution) {
      if (!SLUG.test(institution)) {
        setFilterError("El identificador de institución solo admite letras minúsculas, números y guiones.");
        return;
      }
      next.institution = institution;
    }
    setFilterError(null);
    setState({ kind: "loading" });
    setPage(0);
    setFilters(next);
  }

  return (
    <div className="space-y-4">
      <form onSubmit={onFilter} noValidate className="flex flex-wrap items-end gap-2" aria-label="Filtros">
        <label className="flex flex-col text-sm">
          Ciclo lectivo
          <input inputMode="numeric" value={yearInput} onChange={(e) => setYearInput(e.target.value)} placeholder="2027" className={`${INPUT} w-28`} />
        </label>
        <label className="flex flex-col text-sm">
          Institución (identificador)
          <input
            value={institutionInput}
            onChange={(e) => setInstitutionInput(e.target.value)}
            placeholder="escuela-ejemplo-norte"
            className={INPUT}
          />
        </label>
        <button type="submit" className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800">
          Filtrar
        </button>
      </form>
      {filterError && (
        <p role="alert" className="text-sm text-red-700">
          {filterError}
        </p>
      )}

      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando listas…
        </p>
      )}
      {state.kind === "error" && (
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
      )}
      {state.kind === "ready" && state.result.totalElements === 0 && (
        <p className="text-slate-600">No hay listas publicadas con esos filtros.</p>
      )}
      {state.kind === "ready" && state.result.totalElements > 0 && (
        <>
          <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white">
            {state.result.items.map((item) => (
              <li key={item.versionId} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
                <div>
                  <Link
                    href={`/school-lists/${encodeURIComponent(item.versionId)}`}
                    className="font-medium text-sky-800 hover:underline"
                  >
                    {listTitle(item)}
                  </Link>
                  <div className="text-sm text-slate-600">
                    {item.institutionName} · {LEVEL_LABELS[item.level]} · {item.itemCount} artículos
                  </div>
                </div>
                <span className="text-xs text-slate-500">
                  Versión {item.versionNumber} · publicada el {formatDate(item.publishedAt)}
                </span>
              </li>
            ))}
          </ul>
          <Pagination
            page={state.result.page}
            totalPages={state.result.totalPages}
            onChange={(next) => {
              setState({ kind: "loading" });
              setPage(next);
            }}
          />
        </>
      )}
    </div>
  );
}

type DetailState = { kind: "loading" } | { kind: "ready"; detail: PublishedListDetail } | { kind: "error"; notFound: boolean };

/** Detalle de una versión publicada. Si fue reemplazada se indica que no es la vigente. */
export function PublishedListView({ versionId }: { versionId: string }) {
  const router = useRouter();
  const [state, setState] = useState<DetailState>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    getPublished(versionId)
      .then((detail) => {
        if (active) setState({ kind: "ready", detail });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error", notFound: err instanceof ApiError && err.status === 404 });
      });
    return () => {
      active = false;
    };
  }, [versionId, router]);

  const back = (
    <Link href="/school-lists" className="text-sm text-sky-700 hover:underline">
      ← Volver a las listas
    </Link>
  );
  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando lista…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert" className="space-y-3">
        <p className="text-red-700">
          {state.notFound ? "Esta lista no existe o ya no está disponible." : "No pudimos cargar la lista."}
        </p>
        {back}
      </div>
    );
  }
  const { list, current, items } = state.detail;
  return (
    <div className="space-y-4">
      {back}
      <div>
        <h1 className="text-2xl font-semibold">{listTitle(list)}</h1>
        <p className="text-slate-600">
          {list.institutionName} · {LEVEL_LABELS[list.level]} · Versión {list.versionNumber} · publicada el{" "}
          {formatDate(list.publishedAt)}
        </p>
      </div>
      {!current && (
        <p role="note" className="rounded-md border border-amber-300 bg-amber-50 p-3 text-amber-900">
          Versión reemplazada: la institución publicó una versión más nueva de esta lista.
        </p>
      )}
      <ItemsTable items={items} caption={`Artículos de ${listTitle(list)}`} />
    </div>
  );
}
