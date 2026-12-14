"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import {
  GRADE_NAME_MAX,
  LEVEL_LABELS,
  SORT_ORDER_MAX,
  YEAR_MAX,
  YEAR_MIN,
  createGrade,
  createYear,
  listGrades,
  listYears,
  updateGrade,
  type AcademicYear,
  type EducationLevel,
  type Grade,
} from "@/lib/academics";
import { errorMessage } from "@/lib/school-lists";

type State =
  | { kind: "loading" }
  | { kind: "ready"; years: AcademicYear[]; grades: Grade[] }
  | { kind: "error" };

const INPUT = "rounded-md border border-slate-300 px-3 py-2";
const BUTTON = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-60";
const LEVELS = Object.keys(LEVEL_LABELS) as EducationLevel[];

function parseIntInRange(value: string, min: number, max: number): number | null {
  if (!/^\d+$/.test(value.trim())) return null;
  const n = Number(value.trim());
  return n >= min && n <= max ? n : null;
}

/** Ciclos lectivos y salas/grados de la institución de la sesión. */
export function AcademicStructure() {
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    Promise.all([listYears(), listGrades()])
      .then(([years, grades]) => {
        if (active) setState({ kind: "ready", years, grades });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error" });
      });
    return () => {
      active = false;
    };
  }, [attempt, router]);

  function reload() {
    setAttempt((n) => n + 1);
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert">
        <p className="mb-3 text-red-700">No pudimos cargar los ciclos y grados.</p>
        <button
          type="button"
          onClick={() => {
            setState({ kind: "loading" });
            reload();
          }}
          className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100"
        >
          Reintentar
        </button>
      </div>
    );
  }

  return (
    <div className="grid gap-8 md:grid-cols-2">
      <YearsSection years={state.years} onChange={reload} />
      <GradesSection grades={state.grades} onChange={reload} />
    </div>
  );
}

function YearsSection({ years, onChange }: { years: AcademicYear[]; onChange: () => void }) {
  const [value, setValue] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const year = parseIntInRange(value, YEAR_MIN, YEAR_MAX);
    if (year === null) {
      setError(`Ingresá un año entre ${YEAR_MIN} y ${YEAR_MAX}.`);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await createYear(year);
      setValue("");
      onChange();
    } catch (err) {
      setError(errorMessage(err, "No pudimos crear el ciclo. Intentá de nuevo."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="years-title" className="rounded-lg border border-slate-200 bg-white p-4">
      <h2 id="years-title" className="mb-3 text-lg font-semibold">
        Ciclos lectivos
      </h2>
      {years.length === 0 ? (
        <p className="mb-4 text-slate-600">Todavía no cargaste ciclos lectivos.</p>
      ) : (
        <ul className="mb-4 flex flex-wrap gap-2">
          {years.map((y) => (
            <li key={y.id} className="rounded-full bg-slate-100 px-3 py-1 text-sm">
              {y.year}
            </li>
          ))}
        </ul>
      )}
      <form onSubmit={onSubmit} noValidate className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col text-sm">
          Año
          <input
            inputMode="numeric"
            value={value}
            onChange={(e) => setValue(e.target.value)}
            className={`${INPUT} w-28`}
            aria-describedby={error ? "year-error" : undefined}
          />
        </label>
        <button type="submit" disabled={busy} className={BUTTON}>
          Agregar ciclo
        </button>
      </form>
      {error && (
        <p id="year-error" role="alert" className="mt-2 text-sm text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}

function GradesSection({ grades, onChange }: { grades: Grade[]; onChange: () => void }) {
  const [level, setLevel] = useState<EducationLevel>("INICIAL");
  const [name, setName] = useState("");
  const [order, setOrder] = useState("0");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const trimmed = name.trim();
    const sortOrder = parseIntInRange(order, 0, SORT_ORDER_MAX);
    if (!trimmed || trimmed.length > GRADE_NAME_MAX) {
      setError(`Ingresá un nombre de hasta ${GRADE_NAME_MAX} caracteres.`);
      return;
    }
    if (sortOrder === null) {
      setError(`El orden debe ser un número entre 0 y ${SORT_ORDER_MAX}.`);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await createGrade(level, trimmed, sortOrder);
      setName("");
      setOrder("0");
      onChange();
    } catch (err) {
      setError(errorMessage(err, "No pudimos crear la sala o grado. Intentá de nuevo."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="grades-title" className="rounded-lg border border-slate-200 bg-white p-4">
      <h2 id="grades-title" className="mb-3 text-lg font-semibold">
        Salas y grados
      </h2>
      {grades.length === 0 ? (
        <p className="mb-4 text-slate-600">Todavía no cargaste salas ni grados.</p>
      ) : (
        <ul className="mb-4 divide-y divide-slate-200">
          {grades.map((g) => (
            <GradeRow key={g.id} grade={g} onChange={onChange} />
          ))}
        </ul>
      )}
      <form onSubmit={onSubmit} noValidate className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col text-sm">
          Nivel
          <select value={level} onChange={(e) => setLevel(e.target.value as EducationLevel)} className={INPUT}>
            {LEVELS.map((l) => (
              <option key={l} value={l}>
                {LEVEL_LABELS[l]}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col text-sm">
          Nombre
          <input
            value={name}
            maxLength={GRADE_NAME_MAX}
            onChange={(e) => setName(e.target.value)}
            placeholder="Sala de 4"
            className={INPUT}
          />
        </label>
        <label className="flex flex-col text-sm">
          Orden
          <input inputMode="numeric" value={order} onChange={(e) => setOrder(e.target.value)} className={`${INPUT} w-20`} />
        </label>
        <button type="submit" disabled={busy} className={BUTTON}>
          Agregar
        </button>
      </form>
      {error && (
        <p role="alert" className="mt-2 text-sm text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}

function GradeRow({ grade, onChange }: { grade: Grade; onChange: () => void }) {
  const [editing, setEditing] = useState(false);
  const [name, setName] = useState(grade.name);
  const [order, setOrder] = useState(String(grade.sortOrder));
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function save() {
    const trimmed = name.trim();
    const sortOrder = parseIntInRange(order, 0, SORT_ORDER_MAX);
    if (!trimmed || trimmed.length > GRADE_NAME_MAX || sortOrder === null) {
      setError("Revisá el nombre y el orden.");
      return;
    }
    const changes: { name?: string; sortOrder?: number } = {};
    if (trimmed !== grade.name) changes.name = trimmed;
    if (sortOrder !== grade.sortOrder) changes.sortOrder = sortOrder;
    if (Object.keys(changes).length === 0) {
      setEditing(false);
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await updateGrade(grade.id, changes);
      setEditing(false);
      onChange();
    } catch (err) {
      setError(errorMessage(err, "No pudimos guardar los cambios."));
    } finally {
      setBusy(false);
    }
  }

  if (!editing) {
    return (
      <li className="flex items-center justify-between py-2 text-sm">
        <span>
          <span className="font-medium">{grade.name}</span>
          <span className="text-slate-500"> · {LEVEL_LABELS[grade.level]}</span>
        </span>
        <button type="button" onClick={() => setEditing(true)} className="text-sky-700 hover:underline">
          Editar <span className="sr-only">{grade.name}</span>
        </button>
      </li>
    );
  }
  return (
    <li className="py-2 text-sm">
      <div className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col">
          Nombre
          <input value={name} maxLength={GRADE_NAME_MAX} onChange={(e) => setName(e.target.value)} className={INPUT} />
        </label>
        <label className="flex flex-col">
          Orden
          <input inputMode="numeric" value={order} onChange={(e) => setOrder(e.target.value)} className={`${INPUT} w-20`} />
        </label>
        <button type="button" onClick={save} disabled={busy} className={BUTTON}>
          Guardar
        </button>
        <button
          type="button"
          onClick={() => {
            setEditing(false);
            setName(grade.name);
            setOrder(String(grade.sortOrder));
            setError(null);
          }}
          className="rounded-md border border-slate-300 px-3 py-2 hover:bg-slate-100"
        >
          Cancelar
        </button>
      </div>
      <p className="mt-1 text-slate-500">El nivel ({LEVEL_LABELS[grade.level]}) no se puede cambiar.</p>
      {error && (
        <p role="alert" className="mt-1 text-red-700">
          {error}
        </p>
      )}
    </li>
  );
}
