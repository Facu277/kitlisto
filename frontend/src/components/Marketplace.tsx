"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { LEVEL_LABELS } from "@/lib/academics";
import { ApiError } from "@/lib/api";
import { formatPrice, type PageResult } from "@/lib/catalog";
import {
  institutionLists,
  listOffers,
  MAX_COMPARE,
  PAYMENT_LABELS,
  paymentSummary,
  publicOffer,
  searchInstitutions,
  type InstitutionResult,
  type OfferCard,
  type OfferFilters,
  type OfferSearch,
  type PaymentFilter,
  type PublicList,
  type PublicOfferDetail,
} from "@/lib/marketplace";
import { CATEGORY_LABELS, formatDate, listTitle } from "@/lib/school-lists";
import { PROVINCE_LABELS, type Province } from "@/lib/stores";
import { InquiryForm } from "./Inquiries";
import { OrderForm } from "./Orders";

type Load<T> = { kind: "loading" } | { kind: "ready"; data: T } | { kind: "error"; notFound: boolean };

const INPUT = "rounded-md border border-slate-300 px-3 py-2";
const LINK = "text-sky-800 underline";

function failed(err: unknown): Load<never> {
  return { kind: "error", notFound: err instanceof ApiError && err.status === 404 };
}

function errorText(err: unknown): string {
  return err instanceof ApiError && err.status === 429
    ? "Hiciste muchas consultas seguidas. Esperá unos segundos y volvé a intentar."
    : "No pudimos cargar la información. Intentá de nuevo.";
}

function Loading({ text }: { text: string }) {
  return (
    <p role="status" className="text-slate-600">
      {text}
    </p>
  );
}

/** Aviso de vendedor: la librería vende; KitListo publica. No afirma exenciones legales. */
export function SellerNotice({ sellerName }: { sellerName: string }) {
  return (
    <p className="rounded-md border border-slate-200 bg-slate-50 p-3 text-sm text-slate-700">
      Vende: <strong>{sellerName}</strong>. La librería es la vendedora y responde por los productos, el precio y el
      retiro. KitListo es la plataforma que publica la oferta.
    </p>
  );
}

function listLabel(list: PublicList): string {
  return `${LEVEL_LABELS[list.level] ?? list.level} · ${listTitle(list)}`;
}

// ---------------------------------------------------------------- instituciones

/** Buscador de instituciones con ofertas publicadas. */
export function InstitutionSearch() {
  const [query, setQuery] = useState("");
  const [submitted, setSubmitted] = useState("");
  const [state, setState] = useState<Load<PageResult<InstitutionResult>>>({ kind: "loading" });
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    searchInstitutions(submitted, 0)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (!active) return;
        setError(errorText(err));
        setState(failed(err));
      });
    return () => {
      active = false;
    };
  }, [submitted]);

  function onSubmit(event: FormEvent) {
    event.preventDefault();
    setState({ kind: "loading" });
    setError(null);
    setSubmitted(query);
  }

  return (
    <div className="space-y-4">
      <form role="search" onSubmit={onSubmit} className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col text-sm">
          Institución
          <input
            type="search"
            value={query}
            maxLength={100}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Nombre de la escuela"
            className={`${INPUT} min-w-72`}
          />
        </label>
        <button type="submit" className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800">
          Buscar
        </button>
      </form>
      {state.kind === "loading" && <Loading text="Buscando instituciones…" />}
      {state.kind === "error" && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      {state.kind === "ready" && state.data.items.length === 0 && (
        <p className="text-slate-600">No encontramos instituciones con ofertas publicadas.</p>
      )}
      {state.kind === "ready" && state.data.items.length > 0 && (
        <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white">
          {state.data.items.map((i) => (
            <li key={i.slug} className="flex items-center justify-between gap-3 px-4 py-3">
              <Link href={`/kits/institucion/${i.slug}`} className={`${LINK} font-medium`}>
                {i.name}
              </Link>
              <span className="text-sm text-slate-600">
                {i.listCount} {i.listCount === 1 ? "lista con ofertas" : "listas con ofertas"}
              </span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

/** Listas vigentes de una institución, agrupadas por ciclo lectivo. */
export function InstitutionLists({ slug }: { slug: string }) {
  const [state, setState] = useState<Load<PublicList[]>>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    institutionLists(slug)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState(failed(err));
      });
    return () => {
      active = false;
    };
  }, [slug]);

  if (state.kind === "loading") return <Loading text="Cargando listas…" />;
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        No pudimos cargar las listas.
      </p>
    );
  }
  if (state.data.length === 0) {
    return <p className="text-slate-600">Esta institución no tiene listas publicadas.</p>;
  }
  const years = [...new Set(state.data.map((l) => l.year))];
  return (
    <div className="space-y-6">
      <h1 className="text-2xl font-semibold">{state.data[0]!.institutionName}</h1>
      {years.map((year) => (
        <section key={year} aria-labelledby={`ciclo-${year}`} className="space-y-2">
          <h2 id={`ciclo-${year}`} className="text-lg font-semibold">
            Ciclo lectivo {year}
          </h2>
          <ul className="divide-y divide-slate-200 rounded-lg border border-slate-200 bg-white">
            {state.data
              .filter((l) => l.year === year)
              .map((l) => (
                <li key={l.versionId} className="flex items-center justify-between gap-3 px-4 py-3">
                  <Link href={`/kits/lista/${l.versionId}`} className={`${LINK} font-medium`}>
                    {listLabel(l)}
                  </Link>
                  <span className="text-sm text-slate-600">
                    {l.offerCount === 0
                      ? "Sin ofertas todavía"
                      : `${l.offerCount} ${l.offerCount === 1 ? "oferta" : "ofertas"}`}
                  </span>
                </li>
              ))}
          </ul>
        </section>
      ))}
    </div>
  );
}

// ---------------------------------------------------------------- ofertas de una lista

function Availability({ available }: { available: boolean }) {
  return available ? (
    <span className="font-medium text-emerald-800">Disponible</span>
  ) : (
    <span className="font-medium text-amber-900">Sin stock</span>
  );
}

function coverage(o: OfferCard): string {
  const mandatory = `${o.mandatoryCovered} de ${o.mandatoryTotal} obligatorios`;
  return o.optionalTotal > 0 ? `${mandatory} · ${o.optionalCovered} de ${o.optionalTotal} opcionales` : mandatory;
}

/** Ofertas publicadas de una lista, con filtros y selección para comparar (hasta 3). */
export function ListOffers({ versionId }: { versionId: string }) {
  const [filters, setFilters] = useState<OfferFilters>({});
  // Se conserva el último resultado mientras carga uno nuevo (los filtros no pierden sus opciones).
  const [data, setData] = useState<OfferSearch | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<Load<never> | null>(null);
  const [selected, setSelected] = useState<string[]>([]);

  useEffect(() => {
    let active = true;
    listOffers(versionId, filters)
      .then((next) => {
        if (!active) return;
        setData(next);
        setError(null);
        setLoading(false);
      })
      .catch((err: unknown) => {
        if (!active) return;
        setError(failed(err));
        setLoading(false);
      });
    return () => {
      active = false;
    };
  }, [versionId, filters]);

  function change(next: OfferFilters) {
    setLoading(true);
    setFilters(next);
  }

  function toggle(id: string, checked: boolean) {
    setSelected((current) => (checked ? [...current, id].slice(0, MAX_COMPARE) : current.filter((x) => x !== id)));
  }

  if (error?.kind === "error" && (error.notFound || !data)) {
    return (
      <p role="alert" className="text-red-700">
        {error.notFound ? "Esta lista no existe o ya no tiene una versión vigente." : "No pudimos cargar las ofertas."}
      </p>
    );
  }

  return (
    <div className="space-y-5">
      {data && (
        <div>
          <Link
            href={`/kits/institucion/${data.list.institutionSlug}`}
            className="text-sm text-sky-700 hover:underline"
          >
            ← {data.list.institutionName}
          </Link>
          <h1 className="text-2xl font-semibold">{listLabel(data.list)}</h1>
          <p className="text-slate-600">
            {data.list.institutionName} · {data.list.itemCount} artículos · versión {data.list.versionNumber}
          </p>
        </div>
      )}

      <fieldset className="flex flex-wrap items-end gap-3 rounded-lg border border-slate-200 bg-white p-3">
        <legend className="px-1 text-sm font-medium">Filtrar ofertas</legend>
        <label className="flex flex-col text-sm">
          Forma de cobro
          <select
            value={filters.payment ?? ""}
            onChange={(e) =>
              change({ ...filters, payment: (e.target.value || undefined) as PaymentFilter | undefined })
            }
            className={INPUT}
          >
            <option value="">Todas</option>
            {(Object.keys(PAYMENT_LABELS) as PaymentFilter[]).map((p) => (
              <option key={p} value={p}>
                {PAYMENT_LABELS[p]}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col text-sm">
          Librería
          <select
            value={filters.seller ?? ""}
            onChange={(e) => change({ ...filters, seller: e.target.value || undefined })}
            className={INPUT}
          >
            <option value="">Todas</option>
            {data?.facets.sellers.map((s) => (
              <option key={s.slug} value={s.slug}>
                {s.name}
              </option>
            ))}
          </select>
        </label>
        <label className="flex flex-col text-sm">
          Ciudad de retiro
          <select
            value={filters.city ?? ""}
            onChange={(e) => change({ ...filters, city: e.target.value || undefined })}
            className={INPUT}
          >
            <option value="">Todas</option>
            {data?.facets.cities.map((c) => (
              <option key={c} value={c}>
                {c}
              </option>
            ))}
          </select>
        </label>
        <label className="flex items-center gap-2 text-sm">
          <input
            type="checkbox"
            checked={filters.inStock ?? false}
            onChange={(e) => change({ ...filters, inStock: e.target.checked || undefined })}
          />
          Solo con stock
        </label>
      </fieldset>

      {loading && <Loading text="Cargando ofertas…" />}
      {error && data && (
        <p role="alert" className="text-red-700">
          No pudimos aplicar los filtros. Intentá de nuevo.
        </p>
      )}
      {!loading && data && data.offers.length === 0 && (
        <p className="text-slate-600">No hay ofertas publicadas para esta lista con esos filtros.</p>
      )}
      {!loading && data && data.offers.length > 0 && (
        <>
          <div className="flex flex-wrap items-center gap-3">
            <p className="text-sm text-slate-600" aria-live="polite">
              Elegí hasta {MAX_COMPARE} ofertas para compararlas ({selected.length} elegidas).
            </p>
            {selected.length >= 2 ? (
              <Link
                href={`/kits/comparar?ids=${selected.join(",")}`}
                className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800"
              >
                Comparar ({selected.length})
              </Link>
            ) : null}
          </div>
          <ul className="grid gap-3 md:grid-cols-2">
            {data.offers.map((o) => {
              const checked = selected.includes(o.id);
              return (
                <li key={o.id} className="space-y-2 rounded-lg border border-slate-200 bg-white p-4">
                  <div className="flex items-start justify-between gap-3">
                    <div>
                      <Link href={`/kits/oferta/${o.id}`} className={`${LINK} text-lg font-medium`}>
                        {o.title}
                      </Link>
                      <p className="text-sm text-slate-600">Vende: {o.seller.name}</p>
                    </div>
                    <p className="text-xl font-semibold">{formatPrice(o.price, o.currency)}</p>
                  </div>
                  <p className="text-sm">
                    <Availability available={o.available} /> · {coverage(o)}
                  </p>
                  <p className="text-sm text-slate-700">{paymentSummary(o)}</p>
                  <p className="text-sm text-slate-700">
                    Retiro en {o.pickupCities.join(", ")} · Vigente hasta {formatDate(o.validUntil)}
                  </p>
                  <label className="flex items-center gap-2 text-sm">
                    <input
                      type="checkbox"
                      aria-label={`Comparar ${o.title}`}
                      checked={checked}
                      disabled={!checked && selected.length >= MAX_COMPARE}
                      onChange={(e) => toggle(o.id, e.target.checked)}
                    />
                    Comparar
                  </label>
                </li>
              );
            })}
          </ul>
        </>
      )}
    </div>
  );
}

// ---------------------------------------------------------------- detalle y comparación

function ProductLine({ product }: { product: PublicOfferDetail["items"][number]["product"] }) {
  if (!product) return <span className="text-slate-500">No incluido</span>;
  return (
    <span>
      {product.name}
      {product.brand ? ` (${product.brand})` : ""} × {product.quantity}
    </span>
  );
}

/** Detalle público de una oferta: kit, retiro, cobro y vendedor. */
export function PublicOffer({ offerId }: { offerId: string }) {
  const [state, setState] = useState<Load<PublicOfferDetail>>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    publicOffer(offerId)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState(failed(err));
      });
    return () => {
      active = false;
    };
  }, [offerId]);

  if (state.kind === "loading") return <Loading text="Cargando oferta…" />;
  if (state.kind === "error") {
    return (
      <div role="alert" className="space-y-2">
        <p className="text-red-700">
          {state.notFound ? "Esta oferta no existe o ya no está publicada." : "No pudimos cargar la oferta."}
        </p>
        <Link href="/kits" className={LINK}>
          Buscar otra institución
        </Link>
      </div>
    );
  }
  const { offer, list, stores, items } = state.data;
  return (
    <div className="space-y-6">
      <div>
        <Link href={`/kits/lista/${list.versionId}`} className="text-sm text-sky-700 hover:underline">
          ← Ofertas de {listLabel(list)}
        </Link>
        <h1 className="text-2xl font-semibold">{offer.title}</h1>
        <p className="text-slate-600">
          {list.institutionName} · {listLabel(list)}
        </p>
      </div>
      <SellerNotice sellerName={offer.seller.name} />
      <section aria-labelledby="precio" className="space-y-1">
        <h2 id="precio" className="text-lg font-semibold">
          Precio y cobro
        </h2>
        <p className="text-2xl font-semibold">{formatPrice(offer.price, offer.currency)}</p>
        <p>
          <Availability available={offer.available} /> · {coverage(offer)}
        </p>
        <p>{paymentSummary(offer)}</p>
        <p className="text-sm text-slate-600">
          Vigente {state.data.validFrom ? `desde ${formatDate(state.data.validFrom)} ` : ""}hasta{" "}
          {formatDate(offer.validUntil)}.
        </p>
        {state.data.description && <p className="whitespace-pre-line">{state.data.description}</p>}
      </section>

      <OrderForm detail={state.data} />
      <InquiryForm offerId={offer.id} sellerName={offer.seller.name} />

      <section aria-labelledby="kit" className="space-y-2">
        <h2 id="kit" className="text-lg font-semibold">
          Qué incluye el kit
        </h2>
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="min-w-full text-left text-sm">
            <caption className="sr-only">Artículos de la lista y productos del kit</caption>
            <thead className="bg-slate-100 text-slate-700">
              <tr>
                <th scope="col" className="px-3 py-2 font-medium">
                  Artículo de la lista
                </th>
                <th scope="col" className="px-3 py-2 font-medium">
                  Producto del kit
                </th>
              </tr>
            </thead>
            <tbody>
              {items.map((item) => (
                <tr key={item.position} className="border-t border-slate-200 align-top">
                  <th scope="row" className="px-3 py-2 font-normal">
                    <div className="font-medium">{item.description}</div>
                    <div className="text-slate-600">
                      {CATEGORY_LABELS[item.category]} · {item.mandatory ? "Obligatorio" : "Opcional"} · pide{" "}
                      {item.requestedQuantity}
                    </div>
                    {item.notes && <div className="text-slate-600">{item.notes}</div>}
                  </th>
                  <td className="px-3 py-2">
                    <ProductLine product={item.product} />
                    {item.product && item.product.substitutes.length > 0 && (
                      <div className="text-slate-600">
                        Puede reemplazarse por:{" "}
                        {item.product.substitutes.map((s) => (s.brand ? `${s.name} (${s.brand})` : s.name)).join(", ")}
                      </div>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>

      <section aria-labelledby="retiro" className="space-y-2">
        <h2 id="retiro" className="text-lg font-semibold">
          Dónde se retira
        </h2>
        <ul className="space-y-2">
          {stores.map((s) => (
            <li key={s.id} className="rounded-md border border-slate-200 bg-white p-3">
              <div className="font-medium">{s.name}</div>
              <div>
                {s.addressLine}, {s.city}, {PROVINCE_LABELS[s.province as Province] ?? s.province}
              </div>
              {s.pickupNotes && <div className="text-sm text-slate-600">{s.pickupNotes}</div>}
            </li>
          ))}
        </ul>
      </section>
    </div>
  );
}

/** Comparación lado a lado de hasta 3 ofertas de la misma lista. */
export function OfferCompare({ ids }: { ids: string[] }) {
  const [state, setState] = useState<Load<PublicOfferDetail[]>>({ kind: "loading" });
  const [missing, setMissing] = useState(0);

  useEffect(() => {
    let active = true;
    Promise.allSettled(ids.map((id) => publicOffer(id))).then((results) => {
      if (!active) return;
      const ok = results.flatMap((r) => (r.status === "fulfilled" ? [r.value] : []));
      // Solo se comparan ofertas de la misma lista que la primera disponible.
      const same = ok.filter((d) => d.list.versionId === ok[0]?.list.versionId);
      setMissing(ids.length - same.length);
      setState(same.length > 0 ? { kind: "ready", data: same } : { kind: "error", notFound: true });
    });
    return () => {
      active = false;
    };
  }, [ids]);

  if (ids.length < 2) {
    return (
      <p role="alert" className="text-slate-700">
        Elegí entre 2 y {MAX_COMPARE} ofertas de una lista para compararlas.{" "}
        <Link href="/kits" className={LINK}>
          Buscar una institución
        </Link>
      </p>
    );
  }
  if (state.kind === "loading") return <Loading text="Cargando ofertas…" />;
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        Ninguna de esas ofertas está publicada.
      </p>
    );
  }
  const offers = state.data;
  const list = offers[0]!.list;
  const rows: { label: string; value: (d: PublicOfferDetail) => string }[] = [
    { label: "Vende", value: (d) => d.offer.seller.name },
    { label: "Precio", value: (d) => formatPrice(d.offer.price, d.offer.currency) },
    { label: "Disponibilidad", value: (d) => (d.offer.available ? "Disponible" : "Sin stock") },
    { label: "Cobertura", value: (d) => coverage(d.offer) },
    { label: "Formas de cobro", value: (d) => paymentSummary(d.offer) },
    { label: "Retiro", value: (d) => d.offer.pickupCities.join(", ") },
    { label: "Vigente hasta", value: (d) => formatDate(d.offer.validUntil) },
  ];
  return (
    <div className="space-y-4">
      <div>
        <Link href={`/kits/lista/${list.versionId}`} className="text-sm text-sky-700 hover:underline">
          ← Ofertas de {listLabel(list)}
        </Link>
        <h1 className="text-2xl font-semibold">Comparar ofertas</h1>
        <p className="text-slate-600">
          {list.institutionName} · {listLabel(list)}
        </p>
      </div>
      {missing > 0 && (
        <p role="status" className="text-amber-900">
          {missing === 1
            ? "Una oferta elegida ya no está publicada"
            : `${missing} ofertas elegidas ya no están publicadas`}{" "}
          o es de otra lista: no se incluye.
        </p>
      )}
      <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
        <table className="min-w-full text-left text-sm">
          <caption className="sr-only">Comparación de ofertas</caption>
          <thead className="bg-slate-100 text-slate-700">
            <tr>
              <th scope="col" className="px-3 py-2 font-medium">
                <span className="sr-only">Dato</span>
              </th>
              {offers.map((d) => (
                <th key={d.offer.id} scope="col" className="px-3 py-2 font-medium">
                  <Link href={`/kits/oferta/${d.offer.id}`} className={LINK}>
                    {d.offer.title}
                  </Link>
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <tr key={row.label} className="border-t border-slate-200">
                <th scope="row" className="px-3 py-2 font-medium">
                  {row.label}
                </th>
                {offers.map((d) => (
                  <td key={d.offer.id} className="px-3 py-2">
                    {row.value(d)}
                  </td>
                ))}
              </tr>
            ))}
            {offers[0]!.items.map((item, index) => (
              <tr key={item.position} className="border-t border-slate-200 align-top">
                <th scope="row" className="px-3 py-2 font-normal">
                  {item.description}
                  <span className="text-slate-600"> · {item.mandatory ? "Obligatorio" : "Opcional"}</span>
                </th>
                {offers.map((d) => (
                  <td key={d.offer.id} className="px-3 py-2">
                    <ProductLine product={d.items[index]?.product ?? null} />
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      <p className="text-sm text-slate-600">
        Cada librería es la vendedora de su oferta y responde por sus productos, precio y retiro.
      </p>
    </div>
  );
}
