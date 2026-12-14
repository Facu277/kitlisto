"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { gradeLabel, listGrades, listYears, type AcademicYear, type Grade } from "@/lib/academics";
import type { PageResult } from "@/lib/catalog";
import {
  LIMITS,
  createSchoolList,
  errorMessage,
  formatDate,
  listSchoolLists,
  listTitle,
  type SchoolListSummary,
} from "@/lib/school-lists";
import { Pagination } from "./Pagination";

type State =
  | { kind: "loading" }
  | { kind: "ready"; result: PageResult<SchoolListSummary> }
  | { kind: "error" };

function statusText(list: SchoolListSummary): string {
  if (list.status === "ARCHIVED") return "Archivada";
  const parts: string[] = [];
  if (list.publishedVersion !== null) parts.push(`Vigente: v${list.publishedVersion}`);
  if (list.draftVersion !== null) parts.push(`Borrador: v${list.draftVersion}`);
  return parts.join(" · ") || "Sin versiones";
}

/** Listas de la institución de la sesión, con alta de una lista nueva. */
export function SchoolListIndex() {
  const router = useRouter();
  const [page, setPage] = useState(0);
  const [includeArchived, setIncludeArchived] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listSchoolLists(page, includeArchived)
      .then((result) => {
        if (active) setState({ kind: "ready", result });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error" });
      });
    return () => {
      active = false;
    };
  }, [page, includeArchived, attempt, router]);

  return (
    <div className="space-y-8">
      <CreateListForm onCreated={(id) => router.push(`/institution/lists/${encodeURIComponent(id)}`)} />

      <section aria-labelledby="lists-title">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <h2 id="lists-title" className="text-lg font-semibold">
            Tus listas
          </h2>
          <label className="flex items-center gap-2 text-sm">
            <input
              type="checkbox"
              checked={includeArchived}
              onChange={(e) => {
                setState({ kind: "loading" });
                setPage(0);
                setIncludeArchived(e.target.checked);
              }}
            />
            Mostrar archivadas
          </label>
        </div>
        {state.kind === "loading" && (
          <p role="status" className="text-slate-600">
            Cargando listas…
          </p>
        )}
        {state.kind === "error" && (
          <div role="alert">
            <p className="mb-3 text-red-700">No pudimos cargar las listas.</p>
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
          <p className="text-slate-600">Todavía no hay listas. Creá la primera con el formulario de arriba.</p>
        )}
        {state.kind === "ready" && state.result.totalElements > 0 && (
          <>
            <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white">
              {state.result.items.map((list) => (
                <li key={list.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3">
                  <div>
                    <Link
                      href={`/institution/lists/${encodeURIComponent(list.id)}`}
                      className="font-medium text-sky-800 hover:underline"
                    >
                      {listTitle(list)}
                    </Link>
                    <div className="text-sm text-slate-600">{statusText(list)}</div>
                  </div>
                  <span className="text-xs text-slate-500">Actualizada el {formatDate(list.updatedAt)}</span>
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
      </section>
    </div>
  );
}

type Options = { kind: "loading" } | { kind: "ready"; years: AcademicYear[]; grades: Grade[] } | { kind: "error" };

function CreateListForm({ onCreated }: { onCreated: (id: string) => void }) {
  const [options, setOptions] = useState<Options>({ kind: "loading" });
  const [yearId, setYearId] = useState("");
  const [gradeId, setGradeId] = useState("");
  const [division, setDivision] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let active = true;
    Promise.all([listYears(), listGrades()])
      .then(([years, grades]) => {
        if (!active) return;
        setOptions({ kind: "ready", years, grades });
        setYearId(years[0]?.id ?? "");
        setGradeId(grades[0]?.id ?? "");
      })
      .catch(() => {
        if (active) setOptions({ kind: "error" });
      });
    return () => {
      active = false;
    };
  }, []);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!yearId || !gradeId) {
      setError("Elegí un ciclo y una sala o grado.");
      return;
    }
    const trimmed = division.trim();
    if (trimmed.length > LIMITS.divisionMax) {
      setError(`La división admite hasta ${LIMITS.divisionMax} caracteres.`);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await createSchoolList(yearId, gradeId, trimmed || null);
      onCreated(created.list.id);
    } catch (err) {
      setError(errorMessage(err, "No pudimos crear la lista. Intentá de nuevo."));
      setBusy(false);
    }
  }

  const input = "rounded-md border border-slate-300 px-3 py-2";
  return (
    <section aria-labelledby="new-list-title" className="rounded-lg border border-slate-200 bg-white p-4">
      <h2 id="new-list-title" className="mb-3 text-lg font-semibold">
        Nueva lista
      </h2>
      {options.kind === "loading" && <p className="text-slate-600">Cargando ciclos y grados…</p>}
      {options.kind === "error" && <p className="text-red-700">No pudimos cargar los ciclos y grados.</p>}
      {options.kind === "ready" && (options.years.length === 0 || options.grades.length === 0) && (
        <p className="text-slate-600">
          Primero cargá al menos un ciclo lectivo y una sala o grado en{" "}
          <Link href="/institution/structure" className="text-sky-700 hover:underline">
            Ciclos y grados
          </Link>
          .
        </p>
      )}
      {options.kind === "ready" && options.years.length > 0 && options.grades.length > 0 && (
        <form onSubmit={onSubmit} noValidate className="flex flex-wrap items-end gap-2">
          <label className="flex flex-col text-sm">
            Ciclo lectivo
            <select value={yearId} onChange={(e) => setYearId(e.target.value)} className={input}>
              {options.years.map((y) => (
                <option key={y.id} value={y.id}>
                  {y.year}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col text-sm">
            Sala o grado
            <select value={gradeId} onChange={(e) => setGradeId(e.target.value)} className={input}>
              {options.grades.map((g) => (
                <option key={g.id} value={g.id}>
                  {gradeLabel(g)}
                </option>
              ))}
            </select>
          </label>
          <label className="flex flex-col text-sm">
            División o turno (opcional)
            <input
              value={division}
              maxLength={LIMITS.divisionMax}
              onChange={(e) => setDivision(e.target.value)}
              placeholder="A, Turno tarde…"
              className={input}
            />
          </label>
          <button
            type="submit"
            disabled={busy}
            className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-60"
          >
            Crear lista
          </button>
        </form>
      )}
      {error && (
        <p role="alert" className="mt-2 text-sm text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}
