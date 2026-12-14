"use client";

import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { formatPrice, listProducts, type Product } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import {
  getMappings,
  MAX_SUBSTITUTES,
  saveItemMapping,
  type ItemMapping,
  type MappedProduct,
  type VersionMapping,
} from "@/lib/mappings";
import { CATEGORIES, CATEGORY_LABELS, type ItemCategory } from "@/lib/school-lists";

type State = { kind: "loading" } | { kind: "ready"; mapping: VersionMapping } | { kind: "error" } | { kind: "hidden" };

const BUTTON = "rounded-md border border-slate-300 px-3 py-1 text-sm hover:bg-slate-100 disabled:opacity-50";
const PRIMARY_BUTTON = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";
const INPUT = "rounded-md border border-slate-300 px-3 py-2";

function ProductLabel({ product }: { product: MappedProduct }) {
  return (
    <span>
      <span className="font-medium">{product.name}</span>{" "}
      <span className="font-mono text-xs text-slate-500">{product.sku}</span> ·{" "}
      {formatPrice(product.price, product.currency)}
      {product.status === "ARCHIVED" && (
        <span className="ml-1 rounded bg-amber-100 px-1 text-xs text-amber-900">archivado</span>
      )}
    </span>
  );
}

function coverageText({ totalItems, mappedItems, mandatoryUnmapped }: VersionMapping["coverage"]): string {
  const base = `${mappedItems} de ${totalItems} artículos tienen producto.`;
  if (mandatoryUnmapped === 0) return base;
  return `${base} ${mandatoryUnmapped} ${mandatoryUnmapped === 1 ? "obligatorio no tiene" : "obligatorios no tienen"} producto.`;
}

/**
 * Equivalencias de la librería para una versión publicada: un producto principal y sustitutos por artículo.
 * Con {@code canEdit} (OWNER) y versión vigente permite editarlas; el backend rechaza igual cualquier otra escritura.
 */
export function MappingPanel({ versionId, canEdit = false }: { versionId: string; canEdit?: boolean }) {
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [editing, setEditing] = useState<number | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    getMappings(versionId)
      .then((mapping) => {
        if (active) setState({ kind: "ready", mapping });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        // 404: la lista no está disponible; el detalle de la lista ya lo informa.
        else setState(err instanceof ApiError && err.status === 404 ? { kind: "hidden" } : { kind: "error" });
      });
    return () => {
      active = false;
    };
  }, [versionId, router]);

  if (state.kind === "hidden") return null;
  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando equivalencias…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        No pudimos cargar las equivalencias con tu catálogo.
      </p>
    );
  }

  const { mapping } = state;
  const editable = canEdit && mapping.current;

  function onSaved(saved: ItemMapping) {
    if (state.kind !== "ready") return;
    const items = state.mapping.items.map((i) => (i.position === saved.position ? saved : i));
    const mappedItems = items.filter((i) => i.primary).length;
    const mandatoryUnmapped = items.filter((i) => i.mandatory && !i.primary).length;
    setState({
      kind: "ready",
      mapping: { ...state.mapping, items, coverage: { totalItems: items.length, mappedItems, mandatoryUnmapped } },
    });
    setEditing(null);
    setNotice(`Guardamos las equivalencias del artículo ${saved.position}.`);
  }

  const editingItem = mapping.items.find((i) => i.position === editing) ?? null;

  return (
    <section aria-labelledby="equivalencias" className="space-y-3">
      <h2 id="equivalencias" className="text-lg font-semibold">
        Productos de tu catálogo
      </h2>
      <p>{coverageText(mapping.coverage)}</p>
      {!mapping.current && (
        <p className="text-slate-600">Las equivalencias de una versión reemplazada son de solo lectura.</p>
      )}
      {notice && (
        <p role="status" className="text-emerald-800">
          {notice}
        </p>
      )}

      {editingItem && (
        <MappingEditor
          key={editingItem.position}
          versionId={versionId}
          item={editingItem}
          onCancel={() => setEditing(null)}
          onSaved={onSaved}
          onUnauthorized={() => router.replace("/login")}
        />
      )}

      <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
        <table className="min-w-full text-left text-sm">
          <caption className="sr-only">Productos para cada artículo</caption>
          <thead className="bg-slate-100 text-slate-700">
            <tr>
              <th scope="col" className="px-3 py-2 font-medium">
                #
              </th>
              <th scope="col" className="px-3 py-2 font-medium">
                Artículo
              </th>
              <th scope="col" className="px-3 py-2 font-medium">
                Producto principal
              </th>
              <th scope="col" className="px-3 py-2 font-medium">
                Sustitutos
              </th>
              {editable && (
                <th scope="col" className="px-3 py-2 font-medium">
                  <span className="sr-only">Acciones</span>
                </th>
              )}
            </tr>
          </thead>
          <tbody>
            {mapping.items.map((item) => (
              <tr key={item.position} className="border-t border-slate-200 align-top">
                <td className="px-3 py-2 text-slate-500">{item.position}</td>
                <td className="px-3 py-2">
                  <div className="font-medium">{item.description}</div>
                  <div className="text-slate-600">
                    {CATEGORY_LABELS[item.category]} · {item.mandatory ? "Obligatorio" : "Opcional"}
                  </div>
                </td>
                <td className="px-3 py-2">
                  {item.primary ? (
                    <ProductLabel product={item.primary} />
                  ) : (
                    <span className={item.mandatory ? "text-amber-800" : "text-slate-500"}>Sin producto</span>
                  )}
                </td>
                <td className="px-3 py-2">
                  {item.substitutes.length === 0 ? (
                    <span className="text-slate-500">—</span>
                  ) : (
                    <ol className="list-decimal space-y-1 pl-5">
                      {item.substitutes.map((s) => (
                        <li key={s.id}>
                          <ProductLabel product={s} />
                        </li>
                      ))}
                    </ol>
                  )}
                </td>
                {editable && (
                  <td className="px-3 py-2">
                    <button
                      type="button"
                      className={BUTTON}
                      disabled={editing !== null}
                      onClick={() => {
                        setNotice(null);
                        setEditing(item.position);
                      }}
                    >
                      {item.primary ? "Editar" : "Asignar"}{" "}
                      <span className="sr-only">productos del artículo {item.position}</span>
                    </button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  );
}

type Search = { kind: "idle" } | { kind: "loading" } | { kind: "ready"; products: Product[] } | { kind: "error" };

function MappingEditor({
  versionId,
  item,
  onCancel,
  onSaved,
  onUnauthorized,
}: {
  versionId: string;
  item: ItemMapping;
  onCancel: () => void;
  onSaved: (saved: ItemMapping) => void;
  onUnauthorized: () => void;
}) {
  const [primary, setPrimary] = useState<MappedProduct | null>(item.primary);
  const [substitutes, setSubstitutes] = useState<MappedProduct[]>(item.substitutes);
  const [query, setQuery] = useState("");
  const [category, setCategory] = useState<ItemCategory | "">(item.category);
  const [search, setSearch] = useState<Search>({ kind: "idle" });
  const [saving, setSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const selectedIds = new Set([primary?.id, ...substitutes.map((s) => s.id)].filter(Boolean));
  const hasArchived = [primary, ...substitutes].some((p) => p?.status === "ARCHIVED");

  async function onSearch(event: FormEvent) {
    event.preventDefault();
    setSearch({ kind: "loading" });
    try {
      const page = await listProducts(0, { q: query, category: category || undefined, status: "ACTIVE" });
      setSearch({ kind: "ready", products: page.items });
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) onUnauthorized();
      else setSearch({ kind: "error" });
    }
  }

  function removePrimary() {
    // Sin principal no puede haber sustitutos: el primero pasa a principal.
    const [first, ...rest] = substitutes;
    setPrimary(first ?? null);
    setSubstitutes(rest);
  }

  function move(index: number, delta: number) {
    const next = [...substitutes];
    const [moved] = next.splice(index, 1);
    next.splice(index + delta, 0, moved!);
    setSubstitutes(next);
  }

  async function onSave() {
    setSaving(true);
    setError(null);
    try {
      onSaved(
        await saveItemMapping(
          versionId,
          item.position,
          primary?.id ?? null,
          substitutes.map((s) => s.id),
        ),
      );
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        onUnauthorized();
        return;
      }
      setError(errorMessage(err, "No pudimos guardar las equivalencias. Intentá de nuevo."));
      setSaving(false);
    }
  }

  return (
    <section
      aria-labelledby="editor-equivalencias"
      className="space-y-4 rounded-lg border border-sky-200 bg-sky-50 p-4 text-sm"
    >
      <h3 id="editor-equivalencias" className="text-base font-semibold">
        Artículo {item.position}: {item.description}
      </h3>

      <div className="space-y-2">
        <h4 className="font-medium">Producto principal</h4>
        {primary ? (
          <div className="flex flex-wrap items-center gap-2">
            <ProductLabel product={primary} />
            <button type="button" className={BUTTON} onClick={removePrimary}>
              Quitar <span className="sr-only">producto principal</span>
            </button>
          </div>
        ) : (
          <p className="text-slate-600">Sin producto principal.</p>
        )}
        <h4 className="font-medium">Sustitutos (hasta {MAX_SUBSTITUTES})</h4>
        {substitutes.length === 0 ? (
          <p className="text-slate-600">Sin sustitutos.</p>
        ) : (
          <ol className="list-decimal space-y-1 pl-5">
            {substitutes.map((s, index) => (
              <li key={s.id} className="flex flex-wrap items-center gap-2">
                <ProductLabel product={s} />
                <button type="button" className={BUTTON} disabled={index === 0} onClick={() => move(index, -1)}>
                  ↑ <span className="sr-only">Subir sustituto {index + 1}</span>
                </button>
                <button
                  type="button"
                  className={BUTTON}
                  disabled={index === substitutes.length - 1}
                  onClick={() => move(index, 1)}
                >
                  ↓ <span className="sr-only">Bajar sustituto {index + 1}</span>
                </button>
                <button
                  type="button"
                  className={BUTTON}
                  onClick={() => setSubstitutes(substitutes.filter((x) => x.id !== s.id))}
                >
                  Quitar <span className="sr-only">sustituto {index + 1}</span>
                </button>
              </li>
            ))}
          </ol>
        )}
        {hasArchived && (
          <p className="text-amber-900">Hay productos archivados: reemplazalos o quitalos para poder guardar.</p>
        )}
      </div>

      <form
        onSubmit={(e) => void onSearch(e)}
        aria-label="Buscar en el catálogo"
        className="flex flex-wrap items-end gap-2"
      >
        <label className="flex flex-col">
          Buscar producto
          <input
            type="search"
            value={query}
            maxLength={100}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Nombre o SKU"
            className={INPUT}
          />
        </label>
        <label className="flex flex-col">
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
        <button type="submit" className="rounded-md border border-slate-300 bg-white px-4 py-2 hover:bg-slate-100">
          Buscar
        </button>
      </form>

      {search.kind === "loading" && <p role="status">Buscando…</p>}
      {search.kind === "error" && (
        <p role="alert" className="text-red-700">
          No pudimos buscar en el catálogo.
        </p>
      )}
      {search.kind === "ready" && search.products.length === 0 && (
        <p className="text-slate-600">No hay productos activos que coincidan.</p>
      )}
      {search.kind === "ready" && search.products.length > 0 && (
        <ul aria-label="Resultados de la búsqueda" className="space-y-2">
          {search.products.map((p) => {
            const chosen = selectedIds.has(p.id);
            return (
              <li key={p.id} className="flex flex-wrap items-center gap-2 rounded border border-slate-200 bg-white p-2">
                <ProductLabel product={p} />
                <button type="button" className={BUTTON} disabled={chosen} onClick={() => setPrimary(p)}>
                  Usar como principal <span className="sr-only">{p.name}</span>
                </button>
                <button
                  type="button"
                  className={BUTTON}
                  disabled={chosen || !primary || substitutes.length >= MAX_SUBSTITUTES}
                  onClick={() => setSubstitutes([...substitutes, p])}
                >
                  Agregar como sustituto <span className="sr-only">{p.name}</span>
                </button>
              </li>
            );
          })}
        </ul>
      )}

      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      <div className="flex gap-2">
        <button type="button" className={PRIMARY_BUTTON} disabled={saving || hasArchived} onClick={() => void onSave()}>
          {saving ? "Guardando…" : "Guardar"}
        </button>
        <button type="button" className={BUTTON} onClick={onCancel} disabled={saving}>
          Cancelar
        </button>
      </div>
    </section>
  );
}
