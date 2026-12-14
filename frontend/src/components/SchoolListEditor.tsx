"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { ApiError } from "@/lib/api";
import { LEVEL_LABELS } from "@/lib/academics";
import { emptyItem, moveItem, toEditable, validateItems, type EditableItem } from "@/lib/list-editor";
import {
  CATEGORIES,
  CATEGORY_LABELS,
  LIMITS,
  VERSION_STATUS_LABELS,
  archiveList,
  createNewVersion,
  errorMessage,
  formatDate,
  getSchoolList,
  getVersion,
  listTitle,
  publishList,
  saveDraftItems,
  type ItemCategory,
  type ListVersion,
  type SchoolListDetail,
} from "@/lib/school-lists";
import { isVerified } from "@/lib/session";
import { ItemsTable } from "./ItemsTable";
import { useSession } from "./SessionGate";

type Load = { kind: "loading" } | { kind: "ready"; detail: SchoolListDetail } | { kind: "error"; notFound: boolean };
type Notice = { tone: "error" | "success"; text: string; conflict?: boolean } | null;

const INPUT = "w-full rounded-md border border-slate-300 px-2 py-1.5";
const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";
const SECONDARY = "rounded-md border border-slate-300 px-4 py-2 font-medium hover:bg-slate-100 disabled:opacity-50";

/**
 * Editor de una lista de la institución: borrador (guardar con la revisión que se cargó), publicar, crear una
 * versión nueva desde la vigente, archivar e historial. Si otra pestaña guardó antes, el backend responde
 * REVISION_CONFLICT: lo escrito se conserva en pantalla hasta que el usuario decida recargar.
 */
export function SchoolListEditor({ listId }: { listId: string }) {
  const router = useRouter();
  const me = useSession();
  const verified = isVerified(me);
  const [load, setLoad] = useState<Load>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [rows, setRows] = useState<EditableItem[]>([]);
  const [rowErrors, setRowErrors] = useState<Record<string, string>>({});
  const [dirty, setDirty] = useState(false);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<Notice>(null);

  const applyDetail = useCallback((detail: SchoolListDetail) => {
    setLoad({ kind: "ready", detail });
    setRows(detail.draft ? toEditable(detail.draft.items) : []);
    setRowErrors({});
    setDirty(false);
  }, []);

  useEffect(() => {
    let active = true;
    getSchoolList(listId)
      .then((detail) => {
        if (active) applyDetail(detail);
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setLoad({ kind: "error", notFound: err instanceof ApiError && err.status === 404 });
      });
    return () => {
      active = false;
    };
  }, [listId, attempt, router, applyDetail]);

  // Aviso del navegador al salir con cambios sin guardar.
  useEffect(() => {
    if (!dirty) return;
    const handler = (event: BeforeUnloadEvent) => {
      event.preventDefault();
    };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [dirty]);

  function edit(next: EditableItem[]) {
    setRows(next);
    setDirty(true);
    setNotice(null);
  }

  function updateRow(key: string, changes: Partial<EditableItem>) {
    edit(rows.map((row) => (row.key === key ? { ...row, ...changes } : row)));
  }

  function reload() {
    if (dirty && !window.confirm("Vas a perder los cambios sin guardar. ¿Recargar la lista?")) return;
    setNotice(null);
    setLoad({ kind: "loading" });
    setAttempt((n) => n + 1);
  }

  async function run(action: () => Promise<void>, fallback: string) {
    setBusy(true);
    setNotice(null);
    try {
      await action();
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        router.replace("/login");
        return;
      }
      const conflict = err instanceof ApiError && err.code === "REVISION_CONFLICT";
      setNotice({ tone: "error", text: errorMessage(err, fallback), conflict });
    } finally {
      setBusy(false);
    }
  }

  if (load.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando lista…
      </p>
    );
  }
  if (load.kind === "error") {
    return (
      <div role="alert">
        <p className="mb-3 text-red-700">
          {load.notFound ? "No encontramos esta lista." : "No pudimos cargar la lista."}
        </p>
        <Link href="/institution/lists" className="text-sky-700 hover:underline">
          Volver a las listas
        </Link>
      </div>
    );
  }

  const { detail } = load;
  const { list, draft, published } = detail;
  const archived = list.status !== "ACTIVE";
  const draftRevision = draft?.revision ?? 0;

  async function save() {
    const result = validateItems(rows);
    if (!result.ok) {
      setRowErrors(result.errors);
      setNotice({ tone: "error", text: result.general ?? "Revisá los artículos marcados." });
      return;
    }
    setRowErrors({});
    await run(async () => {
      const saved = await saveDraftItems(list.id, draftRevision, result.items);
      const next: SchoolListDetail = { ...detail, draft: saved };
      setLoad({ kind: "ready", detail: next });
      setRows(toEditable(saved.items));
      setDirty(false);
      setNotice({ tone: "success", text: "Borrador guardado." });
    }, "No pudimos guardar el borrador. Intentá de nuevo.");
  }

  async function publish() {
    if (!draft) return;
    const ok = window.confirm(
      `¿Publicar la versión ${draft.number}? Las librerías van a poder verla` +
        (published ? ` y reemplaza a la versión ${published.number}.` : "."),
    );
    if (!ok) return;
    await run(async () => {
      applyDetail(await publishList(list.id, draftRevision));
      setNotice({ tone: "success", text: `Versión ${draft.number} publicada.` });
    }, "No pudimos publicar la lista. Intentá de nuevo.");
  }

  async function newVersion() {
    await run(async () => {
      applyDetail(await createNewVersion(list.id));
      setNotice({ tone: "success", text: "Se creó un borrador nuevo a partir de la versión vigente." });
    }, "No pudimos crear la versión nueva.");
  }

  async function archive() {
    if (!window.confirm("¿Archivar esta lista? Las librerías dejarán de verla y no se podrá editar.")) return;
    await run(async () => {
      await archiveList(list.id);
      applyDetail(await getSchoolList(list.id));
      setNotice({ tone: "success", text: "Lista archivada." });
    }, "No pudimos archivar la lista.");
  }

  const publishBlocker = !draft
    ? null
    : !verified
      ? "Tu institución todavía no está verificada: podés preparar la lista, pero no publicarla."
      : dirty
        ? "Guardá los cambios antes de publicar."
        : draft.items.length === 0
          ? "Agregá al menos un artículo y guardá antes de publicar."
          : null;

  return (
    <div className="space-y-6">
      <div>
        <Link href="/institution/lists" className="text-sm text-sky-700 hover:underline">
          ← Volver a las listas
        </Link>
        <h1 className="mt-2 text-2xl font-semibold">{listTitle(list)}</h1>
        <p className="text-slate-600">
          {LEVEL_LABELS[list.level]} · {archived ? "Archivada" : "Activa"}
          {published && ` · Vigente: versión ${published.number} (publicada el ${formatDate(published.publishedAt)})`}
        </p>
      </div>

      {notice && (
        <div
          role={notice.tone === "error" ? "alert" : "status"}
          className={`rounded-md border p-3 ${
            notice.tone === "error" ? "border-red-300 bg-red-50 text-red-800" : "border-emerald-300 bg-emerald-50 text-emerald-900"
          }`}
        >
          <p>{notice.text}</p>
          {notice.conflict && (
            <button type="button" onClick={reload} className={`${SECONDARY} mt-2 bg-white`}>
              Recargar la lista
            </button>
          )}
        </div>
      )}

      {draft && !archived && (
        <section aria-labelledby="draft-title" className="space-y-4">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 id="draft-title" className="text-lg font-semibold">
              Borrador · versión {draft.number}
            </h2>
            {dirty && <span className="text-sm text-amber-800">Cambios sin guardar</span>}
          </div>
          <p role="note" className="rounded-md border border-amber-300 bg-amber-50 p-3 text-sm text-amber-900">
            No incluyas nombres ni otros datos de alumnos en las descripciones ni en las notas.
          </p>

          {rows.length === 0 ? (
            <p className="text-slate-600">El borrador no tiene artículos todavía.</p>
          ) : (
            <ol className="space-y-3">
              {rows.map((row, index) => (
                <ItemEditor
                  key={row.key}
                  row={row}
                  index={index}
                  total={rows.length}
                  error={rowErrors[row.key]}
                  disabled={busy}
                  onChange={(changes) => updateRow(row.key, changes)}
                  onMove={(delta) => edit(moveItem(rows, index, delta))}
                  onRemove={() => edit(rows.filter((r) => r.key !== row.key))}
                />
              ))}
            </ol>
          )}

          <div className="flex flex-wrap items-center gap-3">
            <button
              type="button"
              onClick={() => edit([...rows, emptyItem()])}
              disabled={busy || rows.length >= LIMITS.maxItems}
              className={SECONDARY}
            >
              Agregar artículo
            </button>
            <button type="button" onClick={save} disabled={busy || !dirty} className={PRIMARY}>
              Guardar borrador
            </button>
            <button type="button" onClick={publish} disabled={busy || publishBlocker !== null} className={PRIMARY}>
              Publicar versión {draft.number}
            </button>
          </div>
          {publishBlocker && <p className="text-sm text-slate-600">{publishBlocker}</p>}
        </section>
      )}

      {!draft && published && !archived && (
        <section aria-labelledby="current-title" className="space-y-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 id="current-title" className="text-lg font-semibold">
              Versión vigente {published.number}
            </h2>
            <button type="button" onClick={newVersion} disabled={busy} className={PRIMARY}>
              Crear nueva versión
            </button>
          </div>
          <p className="text-sm text-slate-600">
            Las versiones publicadas no se modifican. Para cambiar la lista, creá una versión nueva: se copia esta y
            la editás como borrador.
          </p>
          <ItemsTable items={published.items} caption={`Artículos de la versión ${published.number}`} />
        </section>
      )}

      {archived && published && (
        <section className="space-y-3">
          <h2 className="text-lg font-semibold">Última versión publicada ({published.number})</h2>
          <ItemsTable items={published.items} caption={`Artículos de la versión ${published.number}`} />
        </section>
      )}

      <VersionHistory listId={list.id} detail={detail} />

      {!archived && (
        <div className="border-t border-slate-200 pt-4">
          <button type="button" onClick={archive} disabled={busy} className="text-sm text-red-700 hover:underline disabled:opacity-50">
            Archivar lista
          </button>
        </div>
      )}
    </div>
  );
}

function ItemEditor({
  row,
  index,
  total,
  error,
  disabled,
  onChange,
  onMove,
  onRemove,
}: {
  row: EditableItem;
  index: number;
  total: number;
  error: string | undefined;
  disabled: boolean;
  onChange: (changes: Partial<EditableItem>) => void;
  onMove: (delta: -1 | 1) => void;
  onRemove: () => void;
}) {
  const n = index + 1;
  const errorId = `${row.key}-error`;
  return (
    <li
      aria-label={`Artículo ${n}`}
      className={`rounded-lg border bg-white p-3 ${error ? "border-red-400" : "border-slate-200"}`}
    >
      <div className="grid gap-2 md:grid-cols-[10rem_1fr_6rem]">
        <label className="flex flex-col text-sm">
          Categoría
          <select
            value={row.category}
            onChange={(e) => onChange({ category: e.target.value as ItemCategory })}
            className={INPUT}
            disabled={disabled}
          >
            {CATEGORIES.map((c) => (
              <option key={c} value={c}>
                {CATEGORY_LABELS[c]}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col text-sm">
          Descripción
          <input
            value={row.description}
            maxLength={LIMITS.descriptionMax}
            onChange={(e) => onChange({ description: e.target.value })}
            className={INPUT}
            disabled={disabled}
            aria-invalid={error ? true : undefined}
            aria-describedby={error ? errorId : undefined}
          />
        </label>
        <label className="flex flex-col text-sm">
          Cantidad
          <input
            inputMode="numeric"
            value={row.quantity}
            onChange={(e) => onChange({ quantity: e.target.value })}
            className={INPUT}
            disabled={disabled}
          />
        </label>
      </div>
      <div className="mt-2 grid gap-2 md:grid-cols-[1fr_auto]">
        <label className="flex flex-col text-sm">
          Notas (opcional)
          <input
            value={row.notes}
            maxLength={LIMITS.notesMax}
            onChange={(e) => onChange({ notes: e.target.value })}
            className={INPUT}
            disabled={disabled}
          />
        </label>
        <div className="flex flex-wrap items-end gap-3 text-sm">
          <label className="flex items-center gap-2 py-1.5">
            <input
              type="checkbox"
              checked={row.mandatory}
              onChange={(e) => onChange({ mandatory: e.target.checked })}
              disabled={disabled}
            />
            Obligatorio
          </label>
          <button type="button" onClick={() => onMove(-1)} disabled={disabled || index === 0} className="px-1 py-1.5 disabled:opacity-40">
            ↑<span className="sr-only"> Subir artículo {n}</span>
          </button>
          <button
            type="button"
            onClick={() => onMove(1)}
            disabled={disabled || index === total - 1}
            className="px-1 py-1.5 disabled:opacity-40"
          >
            ↓<span className="sr-only"> Bajar artículo {n}</span>
          </button>
          <button type="button" onClick={onRemove} disabled={disabled} className="py-1.5 text-red-700 hover:underline">
            Quitar<span className="sr-only"> artículo {n}</span>
          </button>
        </div>
      </div>
      {error && (
        <p id={errorId} className="mt-2 text-sm text-red-700">
          {error}
        </p>
      )}
    </li>
  );
}

function VersionHistory({ listId, detail }: { listId: string; detail: SchoolListDetail }) {
  const [shown, setShown] = useState<ListVersion | null>(null);
  const [error, setError] = useState<string | null>(null);
  const older = detail.versions.filter((v) => v.status === "SUPERSEDED");

  if (detail.versions.length === 0) return null;

  async function show(number: number) {
    setError(null);
    try {
      setShown(await getVersion(listId, number));
    } catch (err) {
      setError(errorMessage(err, "No pudimos cargar esa versión."));
    }
  }

  return (
    <section aria-labelledby="history-title" className="space-y-3">
      <h2 id="history-title" className="text-lg font-semibold">
        Historial de versiones
      </h2>
      <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white text-sm">
        {detail.versions.map((v) => (
          <li key={v.id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-2">
            <span>
              Versión {v.number} · {VERSION_STATUS_LABELS[v.status] ?? v.status}
              {v.publishedAt && ` · publicada el ${formatDate(v.publishedAt)}`}
            </span>
            {older.some((o) => o.id === v.id) && (
              <button type="button" onClick={() => show(v.number)} className="text-sky-700 hover:underline">
                Ver versión {v.number}
              </button>
            )}
          </li>
        ))}
      </ul>
      {error && (
        <p role="alert" className="text-sm text-red-700">
          {error}
        </p>
      )}
      {shown && (
        <div className="space-y-2">
          <div className="flex items-center justify-between">
            <h3 className="font-medium">Versión {shown.number} (reemplazada, solo lectura)</h3>
            <button type="button" onClick={() => setShown(null)} className="text-sm text-sky-700 hover:underline">
              Cerrar
            </button>
          </div>
          <ItemsTable items={shown.items} caption={`Artículos de la versión ${shown.number}`} />
        </div>
      )}
    </section>
  );
}
