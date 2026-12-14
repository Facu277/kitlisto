"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { formatPrice, parsePriceInput, priceToInput } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import {
  getOffer,
  MISSING_LABELS,
  OFFER_LIMITS,
  OFFER_STATUS_LABELS,
  replaceOfferItems,
  updateOfferSettings,
  type DepositType,
  type OfferDetail,
  type OfferItem,
} from "@/lib/offers";
import { CATEGORY_LABELS, listTitle } from "@/lib/school-lists";
import { listStores, type Store } from "@/lib/stores";

type State =
  { kind: "loading" } | { kind: "ready"; detail: OfferDetail; stores: Store[] } | { kind: "error"; notFound: boolean };

type Notice = { tone: "error" | "success"; text: string } | null;

const INPUT = "rounded-md border border-slate-300 px-3 py-2 disabled:bg-slate-100";
const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";

function saveErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof ApiError && err.code === "REVISION_CONFLICT") {
    return "La oferta cambió desde que la abriste (quizás en otra pestaña). Recargala para ver la versión actual.";
  }
  return errorMessage(err, fallback);
}

/**
 * Editor de una oferta en borrador: kit (producto y cantidad por artículo), datos comerciales y lo que falta para
 * publicar. Con {@code canEdit} (OWNER) y oferta en borrador permite guardar; el backend valida todo igual.
 */
export function OfferEditor({ offerId, canEdit = false }: { offerId: string; canEdit?: boolean }) {
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [notice, setNotice] = useState<Notice>(null);

  useEffect(() => {
    let active = true;
    Promise.all([getOffer(offerId), listStores(false)])
      .then(([detail, stores]) => {
        if (active) setState({ kind: "ready", detail, stores });
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) router.replace("/login");
        else setState({ kind: "error", notFound: err instanceof ApiError && err.status === 404 });
      });
    return () => {
      active = false;
    };
  }, [offerId, router]);

  const back = (
    <Link href="/offers" className="text-sm text-sky-700 hover:underline">
      ← Volver a las ofertas
    </Link>
  );
  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando oferta…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert" className="space-y-3">
        <p className="text-red-700">{state.notFound ? "Esta oferta no existe." : "No pudimos cargar la oferta."}</p>
        {back}
      </div>
    );
  }

  const { detail, stores } = state;
  const { offer, list, readiness } = detail;
  const editable = canEdit && offer.status === "DRAFT";

  function onSaved(next: OfferDetail, text: string) {
    if (state.kind !== "ready") return;
    setState({ ...state, detail: next });
    setNotice({ tone: "success", text });
  }
  function onError(err: unknown, fallback: string) {
    if (err instanceof ApiError && err.status === 401) {
      router.replace("/login");
      return;
    }
    setNotice({ tone: "error", text: saveErrorMessage(err, fallback) });
  }

  return (
    <div className="space-y-6">
      {back}
      <div>
        <h1 className="text-2xl font-semibold">{offer.title}</h1>
        <p className="text-slate-600">
          {OFFER_STATUS_LABELS[offer.status]} ·{" "}
          {list ? (
            <Link href={`/school-lists/${list.versionId}`} className="text-sky-800 underline">
              {list.institutionName} · {listTitle(list)} · versión {list.versionNumber}
            </Link>
          ) : (
            "Lista no disponible"
          )}
        </p>
      </div>

      <section aria-labelledby="publicar" className="rounded-lg border border-slate-200 bg-white p-4">
        <h2 id="publicar" className="mb-2 text-lg font-semibold">
          Para publicar
        </h2>
        {readiness.ready ? (
          <p className="text-emerald-800">La oferta está completa.</p>
        ) : (
          <ul className="list-disc space-y-1 pl-5 text-amber-900">
            {readiness.missing.map((code) => (
              <li key={code}>
                {MISSING_LABELS[code] ?? code}
                {code === "MANDATORY_ITEMS_MISSING" && ` (${readiness.mandatoryMissing})`}
              </li>
            ))}
          </ul>
        )}
      </section>

      {notice && (
        <p
          role={notice.tone === "error" ? "alert" : "status"}
          className={notice.tone === "error" ? "text-red-700" : "text-emerald-800"}
        >
          {notice.text}
        </p>
      )}

      <KitForm
        detail={detail}
        editable={editable && list !== null}
        onSaved={(next) => onSaved(next, "Guardamos el kit.")}
        onError={(err) => onError(err, "No pudimos guardar el kit.")}
        onInvalid={(text) => setNotice({ tone: "error", text })}
      />
      <SettingsForm
        detail={detail}
        stores={stores}
        editable={editable}
        onSaved={(next) => onSaved(next, "Guardamos los datos de la oferta.")}
        onError={(err) => onError(err, "No pudimos guardar los datos de la oferta.")}
        onInvalid={(text) => setNotice({ tone: "error", text })}
      />
    </div>
  );
}

type Line = { include: boolean; productId: string; quantity: string };

function initialLines(items: OfferItem[]): Record<number, Line> {
  const lines: Record<number, Line> = {};
  for (const item of items) {
    lines[item.position] = {
      include: item.product !== null,
      productId: item.product?.id ?? item.options[0]?.id ?? "",
      quantity: String(item.quantity ?? item.requestedQuantity ?? 1),
    };
  }
  return lines;
}

function KitForm({
  detail,
  editable,
  onSaved,
  onError,
  onInvalid,
}: {
  detail: OfferDetail;
  editable: boolean;
  onSaved: (next: OfferDetail) => void;
  onError: (err: unknown) => void;
  onInvalid: (text: string) => void;
}) {
  const [lines, setLines] = useState<Record<number, Line>>(() => initialLines(detail.items));
  const [saving, setSaving] = useState(false);

  function update(position: number, change: Partial<Line>) {
    setLines((current) => ({ ...current, [position]: { ...current[position]!, ...change } }));
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const items = [];
    for (const item of detail.items) {
      const line = lines[item.position];
      if (!line?.include) continue;
      const quantity = Number(line.quantity);
      if (!Number.isInteger(quantity) || quantity < OFFER_LIMITS.quantityMin || quantity > OFFER_LIMITS.quantityMax) {
        onInvalid(`La cantidad del artículo ${item.position} debe ser un número entero entre 1 y 999.`);
        return;
      }
      if (!line.productId) {
        onInvalid(`Elegí un producto para el artículo ${item.position}.`);
        return;
      }
      items.push({ position: item.position, productId: line.productId, quantity });
    }
    setSaving(true);
    try {
      onSaved(await replaceOfferItems(detail.offer.id, detail.offer.revision, items));
    } catch (err) {
      onError(err);
      setSaving(false);
    }
  }

  return (
    <section aria-labelledby="kit" className="space-y-3">
      <h2 id="kit" className="text-lg font-semibold">
        Kit
      </h2>
      <p>
        Precio sugerido (suma del catálogo):{" "}
        <strong>{formatPrice(detail.suggestedPrice, detail.offer.currency)}</strong>
      </p>
      <form onSubmit={(e) => void onSubmit(e)} noValidate>
        <fieldset disabled={!editable || saving} className="space-y-3">
          <legend className="sr-only">Productos del kit</legend>
          <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
            <table className="min-w-full text-left text-sm">
              <caption className="sr-only">Artículos de la lista y productos del kit</caption>
              <thead className="bg-slate-100 text-slate-700">
                <tr>
                  <th scope="col" className="px-3 py-2 font-medium">
                    #
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Artículo
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    En el kit
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Producto
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Cantidad
                  </th>
                </tr>
              </thead>
              <tbody>
                {detail.items.map((item) => {
                  const line = lines[item.position]!;
                  const label = item.description ?? `Artículo ${item.position}`;
                  const current = item.product;
                  const currentIsOption = current !== null && item.options.some((o) => o.id === current.id);
                  return (
                    <tr key={item.position} className="border-t border-slate-200 align-top">
                      <td className="px-3 py-2 text-slate-500">{item.position}</td>
                      <td className="px-3 py-2">
                        <div className="font-medium">{label}</div>
                        {item.category && (
                          <div className="text-slate-600">
                            {CATEGORY_LABELS[item.category]} · {item.mandatory ? "Obligatorio" : "Opcional"} · pide{" "}
                            {item.requestedQuantity}
                          </div>
                        )}
                      </td>
                      <td className="px-3 py-2">
                        <input
                          type="checkbox"
                          aria-label={`Incluir artículo ${item.position}`}
                          checked={line.include}
                          disabled={item.options.length === 0 && !line.include}
                          onChange={(e) => update(item.position, { include: e.target.checked })}
                        />
                      </td>
                      <td className="px-3 py-2">
                        {item.options.length === 0 && !current ? (
                          <span className="text-slate-500">Sin equivalencias</span>
                        ) : (
                          <select
                            aria-label={`Producto del artículo ${item.position}`}
                            value={line.productId}
                            onChange={(e) => update(item.position, { productId: e.target.value })}
                            className={INPUT}
                          >
                            {current && !currentIsOption && (
                              <option value={current.id}>{current.name} (no disponible)</option>
                            )}
                            {item.options.map((o, index) => (
                              <option key={o.id} value={o.id}>
                                {o.name} · {formatPrice(o.price, o.currency)}
                                {index === 0 ? "" : " (sustituto)"}
                              </option>
                            ))}
                          </select>
                        )}
                      </td>
                      <td className="px-3 py-2">
                        <input
                          type="number"
                          inputMode="numeric"
                          min={OFFER_LIMITS.quantityMin}
                          max={OFFER_LIMITS.quantityMax}
                          aria-label={`Cantidad del artículo ${item.position}`}
                          value={line.quantity}
                          onChange={(e) => update(item.position, { quantity: e.target.value })}
                          className={`${INPUT} w-20`}
                        />
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          {editable && (
            <button type="submit" className={PRIMARY}>
              {saving ? "Guardando…" : "Guardar kit"}
            </button>
          )}
        </fieldset>
      </form>
    </section>
  );
}

function SettingsForm({
  detail,
  stores,
  editable,
  onSaved,
  onError,
  onInvalid,
}: {
  detail: OfferDetail;
  stores: Store[];
  editable: boolean;
  onSaved: (next: OfferDetail) => void;
  onError: (err: unknown) => void;
  onInvalid: (text: string) => void;
}) {
  const { offer } = detail;
  const [title, setTitle] = useState(offer.title);
  const [description, setDescription] = useState(offer.description ?? "");
  const [price, setPrice] = useState(offer.price ? priceToInput(offer.price) : "");
  const [validFrom, setValidFrom] = useState(offer.validFrom ?? "");
  const [validUntil, setValidUntil] = useState(offer.validUntil ?? "");
  const [storeIds, setStoreIds] = useState<string[]>(detail.storeIds);
  const [payAtStore, setPayAtStore] = useState(offer.payAtStore);
  const [depositType, setDepositType] = useState<DepositType | "">(offer.deposit?.type ?? "");
  const [depositValue, setDepositValue] = useState(
    offer.deposit
      ? offer.deposit.type === "PERCENT"
        ? String(Number(offer.deposit.value))
        : priceToInput(offer.deposit.value)
      : "",
  );
  const [payOnline, setPayOnline] = useState(offer.payOnline);
  const [saving, setSaving] = useState(false);

  // Sucursales elegidas que se archivaron: se muestran para poder quitarlas.
  const archivedSelected = storeIds.filter((id) => !stores.some((s) => s.id === id));

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!title.trim()) {
      onInvalid("El título es obligatorio.");
      return;
    }
    let finalPrice: string | null = null;
    if (price.trim()) {
      finalPrice = parsePriceInput(price);
      if (finalPrice === null) {
        onInvalid("El precio debe ser un número con hasta 2 decimales, sin separador de miles.");
        return;
      }
    }
    let deposit: { type: DepositType; value: string } | null = null;
    if (depositType === "PERCENT") {
      const value = Number(depositValue);
      if (!Number.isInteger(value) || value < 1 || value > 99) {
        onInvalid("El porcentaje de seña debe ser un número entero entre 1 y 99.");
        return;
      }
      deposit = { type: "PERCENT", value: String(value) };
    } else if (depositType === "FIXED") {
      const value = parsePriceInput(depositValue);
      if (value === null || Number(value) <= 0) {
        onInvalid("La seña fija debe ser un monto mayor que cero.");
        return;
      }
      deposit = { type: "FIXED", value };
    }
    if (validFrom && validUntil && validUntil < validFrom) {
      onInvalid("La fecha de fin de la vigencia no puede ser anterior a la de inicio.");
      return;
    }
    setSaving(true);
    try {
      onSaved(
        await updateOfferSettings(offer.id, offer.revision, {
          title: title.trim(),
          description: description.trim() || null,
          price: finalPrice,
          validFrom: validFrom || null,
          validUntil: validUntil || null,
          storeIds: storeIds.filter((id) => stores.some((s) => s.id === id)),
          payAtStore,
          deposit,
          payOnline,
        }),
      );
    } catch (err) {
      onError(err);
      setSaving(false);
    }
  }

  return (
    <section aria-labelledby="datos" className="space-y-3">
      <h2 id="datos" className="text-lg font-semibold">
        Datos de la oferta
      </h2>
      <form onSubmit={(e) => void onSubmit(e)} noValidate>
        <fieldset disabled={!editable || saving} className="grid max-w-2xl gap-4">
          <legend className="sr-only">Datos comerciales</legend>
          <label className="flex flex-col text-sm">
            Título
            <input
              value={title}
              maxLength={OFFER_LIMITS.titleMax}
              onChange={(e) => setTitle(e.target.value)}
              className={INPUT}
            />
          </label>
          <label className="flex flex-col text-sm">
            Descripción (opcional)
            <textarea
              value={description}
              maxLength={OFFER_LIMITS.descriptionMax}
              rows={3}
              onChange={(e) => setDescription(e.target.value)}
              className={INPUT}
            />
          </label>
          <label className="flex flex-col text-sm">
            Precio final del kit (ARS)
            <input
              inputMode="decimal"
              value={price}
              onChange={(e) => setPrice(e.target.value)}
              placeholder={priceToInput(detail.suggestedPrice)}
              className={`${INPUT} w-48`}
            />
          </label>
          <div className="flex flex-wrap gap-4">
            <label className="flex flex-col text-sm">
              Vigente desde
              <input type="date" value={validFrom} onChange={(e) => setValidFrom(e.target.value)} className={INPUT} />
            </label>
            <label className="flex flex-col text-sm">
              Vigente hasta
              <input type="date" value={validUntil} onChange={(e) => setValidUntil(e.target.value)} className={INPUT} />
            </label>
          </div>

          <fieldset className="space-y-1">
            <legend className="text-sm font-medium">Sucursales de retiro</legend>
            {stores.length === 0 && (
              <p className="text-sm text-slate-600">
                No tenés sucursales activas.{" "}
                <Link href="/stores" className="text-sky-800 underline">
                  Crear una sucursal
                </Link>
              </p>
            )}
            {stores.map((store) => (
              <label key={store.id} className="flex items-center gap-2 text-sm">
                <input
                  type="checkbox"
                  checked={storeIds.includes(store.id)}
                  onChange={(e) =>
                    setStoreIds(e.target.checked ? [...storeIds, store.id] : storeIds.filter((id) => id !== store.id))
                  }
                />
                {store.name} · {store.city}
              </label>
            ))}
            {archivedSelected.length > 0 && (
              <p className="text-sm text-amber-900">
                Hay {archivedSelected.length} sucursal(es) archivada(s) elegida(s): se quitarán al guardar.
              </p>
            )}
          </fieldset>

          <fieldset className="space-y-2">
            <legend className="text-sm font-medium">Formas de cobro</legend>
            <label className="flex items-center gap-2 text-sm">
              <input type="checkbox" checked={payAtStore} onChange={(e) => setPayAtStore(e.target.checked)} />
              Pago total en el local
            </label>
            <div className="flex flex-wrap items-end gap-3">
              <label className="flex flex-col text-sm">
                Seña
                <select
                  value={depositType}
                  onChange={(e) => setDepositType(e.target.value as DepositType | "")}
                  className={INPUT}
                >
                  <option value="">Sin seña</option>
                  <option value="FIXED">Monto fijo</option>
                  <option value="PERCENT">Porcentaje</option>
                </select>
              </label>
              {depositType && (
                <label className="flex flex-col text-sm">
                  {depositType === "PERCENT" ? "Porcentaje de seña" : "Monto de seña (ARS)"}
                  <input
                    inputMode={depositType === "PERCENT" ? "numeric" : "decimal"}
                    value={depositValue}
                    onChange={(e) => setDepositValue(e.target.value)}
                    className={`${INPUT} w-32`}
                  />
                </label>
              )}
            </div>
            <label className="flex items-center gap-2 text-sm">
              <input type="checkbox" checked={payOnline} onChange={(e) => setPayOnline(e.target.checked)} />
              Pago online (simulado en este entorno)
            </label>
          </fieldset>

          {editable && (
            <div>
              <button type="submit" className={PRIMARY}>
                {saving ? "Guardando…" : "Guardar datos"}
              </button>
            </div>
          )}
        </fieldset>
      </form>
    </section>
  );
}
