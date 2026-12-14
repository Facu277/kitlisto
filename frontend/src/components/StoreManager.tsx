"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { errorMessage } from "@/lib/errors";
import {
  PROVINCES,
  PROVINCE_LABELS,
  STORE_LIMITS,
  archiveStore,
  createStore,
  listStores,
  updateStore,
  type Province,
  type Store,
  type StoreInput,
} from "@/lib/stores";

type State = { kind: "loading" } | { kind: "ready"; stores: Store[] } | { kind: "error"; message: string };
type Editor = { mode: "closed" } | { mode: "create" } | { mode: "edit"; store: Store };

const INPUT = "w-full rounded-md border border-slate-300 px-3 py-2";

/** Sucursales de la librería. Con {@code canEdit} (OWNER) permite crear, editar y archivar. */
export function StoreManager({ canEdit }: { canEdit: boolean }) {
  const router = useRouter();
  const [includeArchived, setIncludeArchived] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<State>({ kind: "loading" });
  const [editor, setEditor] = useState<Editor>({ mode: "closed" });
  const [notice, setNotice] = useState<{ tone: "error" | "success"; text: string } | null>(null);

  useEffect(() => {
    let active = true;
    listStores(includeArchived)
      .then((stores) => {
        if (active) setState({ kind: "ready", stores });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error", message: errorMessage(err, "No pudimos cargar las sucursales.") });
      });
    return () => {
      active = false;
    };
  }, [includeArchived, attempt, router]);

  function reload() {
    setState({ kind: "loading" });
    setAttempt((n) => n + 1);
  }

  async function onArchive(store: Store) {
    if (!window.confirm(`¿Archivar "${store.name}"? No se podrá elegir para nuevas ofertas.`)) return;
    setNotice(null);
    try {
      await archiveStore(store.id);
      setNotice({ tone: "success", text: `"${store.name}" quedó archivada.` });
      reload();
    } catch (err) {
      setNotice({ tone: "error", text: errorMessage(err, "No pudimos archivar la sucursal.") });
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={includeArchived}
            onChange={(e) => {
              setState({ kind: "loading" });
              setIncludeArchived(e.target.checked);
            }}
          />
          Mostrar archivadas
        </label>
        {canEdit && editor.mode === "closed" && (
          <button
            type="button"
            onClick={() => {
              setNotice(null);
              setEditor({ mode: "create" });
            }}
            className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800"
          >
            Nueva sucursal
          </button>
        )}
      </div>

      {canEdit && editor.mode !== "closed" && (
        <StoreForm
          key={editor.mode === "edit" ? editor.store.id : "new"}
          store={editor.mode === "edit" ? editor.store : undefined}
          onCancel={() => setEditor({ mode: "closed" })}
          onSaved={(saved) => {
            setNotice({ tone: "success", text: `Guardamos "${saved.name}".` });
            setEditor({ mode: "closed" });
            reload();
          }}
        />
      )}

      {notice && (
        <p role={notice.tone === "error" ? "alert" : "status"} className={notice.tone === "error" ? "text-red-700" : "text-emerald-800"}>
          {notice.text}
        </p>
      )}

      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando sucursales…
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
      {state.kind === "ready" && state.stores.length === 0 && (
        <p className="text-slate-600">
          {canEdit ? "Todavía no cargaste sucursales." : "La librería todavía no tiene sucursales cargadas."}
        </p>
      )}
      {state.kind === "ready" && state.stores.length > 0 && (
        <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white">
          {state.stores.map((store) => (
            <li key={store.id} className="flex flex-wrap items-start justify-between gap-3 px-4 py-3">
              <div>
                <div className="font-medium">
                  {store.name}
                  {store.status === "ARCHIVED" && <span className="ml-2 text-xs text-slate-500">(archivada)</span>}
                </div>
                <div className="text-sm text-slate-600">
                  {store.addressLine}, {store.city}, {PROVINCE_LABELS[store.province] ?? store.province}
                </div>
                {store.pickupNotes && <div className="whitespace-pre-line text-sm text-slate-500">{store.pickupNotes}</div>}
              </div>
              {canEdit && store.status === "ACTIVE" && (
                <span className="flex gap-3 text-sm">
                  <button
                    type="button"
                    onClick={() => {
                      setNotice(null);
                      setEditor({ mode: "edit", store });
                    }}
                    className="text-sky-700 hover:underline"
                  >
                    Editar <span className="sr-only">{store.name}</span>
                  </button>
                  <button type="button" onClick={() => onArchive(store)} className="text-red-700 hover:underline">
                    Archivar <span className="sr-only">{store.name}</span>
                  </button>
                </span>
              )}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function StoreForm({ store, onSaved, onCancel }: { store?: Store; onSaved: (s: Store) => void; onCancel: () => void }) {
  const editing = store !== undefined;
  const [name, setName] = useState(store?.name ?? "");
  const [addressLine, setAddressLine] = useState(store?.addressLine ?? "");
  const [city, setCity] = useState(store?.city ?? "");
  const [province, setProvince] = useState<Province | "">(store?.province ?? "");
  const [pickupNotes, setPickupNotes] = useState(store?.pickupNotes ?? "");
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const input: StoreInput | null =
      name.trim() && addressLine.trim() && city.trim() && province
        ? { name: name.trim(), addressLine: addressLine.trim(), city: city.trim(), province, pickupNotes: pickupNotes.trim() || null }
        : null;
    if (!input) {
      setError("Completá nombre, dirección, ciudad y provincia.");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      if (!editing) {
        onSaved(await createStore(input));
        return;
      }
      const changes: Partial<StoreInput> = {};
      if (input.name !== store.name) changes.name = input.name;
      if (input.addressLine !== store.addressLine) changes.addressLine = input.addressLine;
      if (input.city !== store.city) changes.city = input.city;
      if (input.province !== store.province) changes.province = input.province;
      if ((input.pickupNotes ?? null) !== (store.pickupNotes ?? null)) changes.pickupNotes = input.pickupNotes ?? "";
      onSaved(Object.keys(changes).length === 0 ? store : await updateStore(store.id, changes));
    } catch (err) {
      setError(errorMessage(err, "No pudimos guardar la sucursal. Intentá de nuevo."));
      setBusy(false);
    }
  }

  return (
    <form
      onSubmit={onSubmit}
      noValidate
      aria-label={editing ? `Editar ${store.name}` : "Nueva sucursal"}
      className="space-y-3 rounded-lg border border-slate-200 bg-white p-4"
    >
      <h2 className="text-lg font-semibold">{editing ? `Editar ${store.name}` : "Nueva sucursal"}</h2>
      <div className="grid gap-3 md:grid-cols-2">
        <label className="flex flex-col gap-1 text-sm">
          Nombre
          <input value={name} maxLength={STORE_LIMITS.nameMax} onChange={(e) => setName(e.target.value)} className={INPUT} />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          Dirección
          <input value={addressLine} maxLength={STORE_LIMITS.addressMax} onChange={(e) => setAddressLine(e.target.value)} className={INPUT} />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          Ciudad
          <input value={city} maxLength={STORE_LIMITS.cityMax} onChange={(e) => setCity(e.target.value)} className={INPUT} />
        </label>
        <label className="flex flex-col gap-1 text-sm">
          Provincia
          <select value={province} onChange={(e) => setProvince(e.target.value as Province | "")} className={INPUT}>
            <option value="">Elegí una provincia</option>
            {PROVINCES.map((p) => (
              <option key={p} value={p}>
                {PROVINCE_LABELS[p]}
              </option>
            ))}
          </select>
        </label>
      </div>
      <label className="flex flex-col gap-1 text-sm">
        Notas de retiro (opcional)
        <textarea
          value={pickupNotes}
          maxLength={STORE_LIMITS.notesMax}
          onChange={(e) => setPickupNotes(e.target.value)}
          rows={2}
          placeholder="Horarios, indicaciones para retirar…"
          className={INPUT}
        />
      </label>
      {error && (
        <p role="alert" className="text-sm text-red-700">
          {error}
        </p>
      )}
      <div className="flex gap-3">
        <button type="submit" disabled={busy} className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-60">
          {editing ? "Guardar cambios" : "Crear sucursal"}
        </button>
        <button type="button" onClick={onCancel} className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100">
          Cancelar
        </button>
      </div>
    </form>
  );
}
