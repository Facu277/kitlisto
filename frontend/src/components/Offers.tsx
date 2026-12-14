"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { formatPrice, type PageResult } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import {
  createOffer,
  listOffers,
  OFFER_LIMITS,
  OFFER_STATUS_LABELS,
  type OfferStatus,
  type OfferSummary,
} from "@/lib/offers";
import { listTitle } from "@/lib/school-lists";
import { Pagination } from "./Pagination";

type State = { kind: "loading" } | { kind: "ready"; result: PageResult<OfferSummary> } | { kind: "error" };

const INPUT = "rounded-md border border-slate-300 px-3 py-2";

/** Ofertas de la librería, filtrables por estado. */
export function OfferList() {
  const router = useRouter();
  const [page, setPage] = useState(0);
  const [status, setStatus] = useState<OfferStatus | "">("");
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listOffers(page, status || undefined)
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
  }, [page, status, router]);

  return (
    <div className="space-y-4">
      <p className="text-slate-600">
        Para crear una oferta, abrí una lista escolar desde{" "}
        <Link href="/school-lists" className="text-sky-800 underline">
          Listas escolares
        </Link>{" "}
        y usá «Crear oferta».
      </p>
      <label className="flex w-fit flex-col text-sm">
        Estado
        <select
          value={status}
          onChange={(e) => {
            setState({ kind: "loading" });
            setPage(0);
            setStatus(e.target.value as OfferStatus | "");
          }}
          className={INPUT}
        >
          <option value="">Todos</option>
          {(Object.keys(OFFER_STATUS_LABELS) as OfferStatus[]).map((s) => (
            <option key={s} value={s}>
              {OFFER_STATUS_LABELS[s]}
            </option>
          ))}
        </select>
      </label>

      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando ofertas…
        </p>
      )}
      {state.kind === "error" && (
        <p role="alert" className="text-red-700">
          No pudimos cargar las ofertas.
        </p>
      )}
      {state.kind === "ready" && state.result.totalElements === 0 && (
        <p className="text-slate-600">Todavía no hay ofertas{status ? " con ese estado" : ""}.</p>
      )}
      {state.kind === "ready" && state.result.totalElements > 0 && (
        <div>
          <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
            <table className="min-w-full text-left text-sm">
              <caption className="sr-only">Ofertas de la librería</caption>
              <thead className="bg-slate-100 text-slate-700">
                <tr>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Oferta
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Lista
                  </th>
                  <th scope="col" className="px-3 py-2 font-medium">
                    Estado
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Precio
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Productos
                  </th>
                  <th scope="col" className="px-3 py-2 text-right font-medium">
                    Stock
                  </th>
                </tr>
              </thead>
              <tbody>
                {state.result.items.map(({ offer, list, lineCount }) => (
                  <tr key={offer.id} className="border-t border-slate-200">
                    <td className="px-3 py-2">
                      <Link href={`/offers/${offer.id}`} className="font-medium text-sky-800 underline">
                        {offer.title}
                      </Link>
                    </td>
                    <td className="px-3 py-2">
                      {list ? `${list.institutionName} · ${listTitle(list)}` : "Lista no disponible"}
                    </td>
                    <td className="px-3 py-2">{OFFER_STATUS_LABELS[offer.status]}</td>
                    <td className="px-3 py-2 text-right">
                      {offer.price ? formatPrice(offer.price, offer.currency) : "—"}
                    </td>
                    <td className="px-3 py-2 text-right">{lineCount}</td>
                    <td className="px-3 py-2 text-right">{offer.availableKits}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
          <Pagination
            page={state.result.page}
            totalPages={state.result.totalPages}
            onChange={(next) => {
              setState({ kind: "loading" });
              setPage(next);
            }}
          />
        </div>
      )}
    </div>
  );
}

/** Crea una oferta en borrador sobre una versión de lista y abre el editor (solo propietario). */
export function CreateOfferForm({ versionId, defaultTitle }: { versionId: string; defaultTitle: string }) {
  const router = useRouter();
  const [title, setTitle] = useState(defaultTitle);
  const [fromMappings, setFromMappings] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (!title.trim()) {
      setError("Escribí un título para la oferta.");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      const created = await createOffer(versionId, title.trim(), fromMappings);
      router.push(`/offers/${created.offer.id}`);
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        router.replace("/login");
        return;
      }
      setError(
        err instanceof ApiError && err.code === "LIST_VERSION_NOT_CURRENT"
          ? "Esta versión fue reemplazada: creá la oferta sobre la versión vigente."
          : errorMessage(err, "No pudimos crear la oferta. Intentá de nuevo."),
      );
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="crear-oferta" className="space-y-3 rounded-lg border border-slate-200 bg-white p-4">
      <h2 id="crear-oferta" className="text-lg font-semibold">
        Crear oferta
      </h2>
      <form onSubmit={(e) => void onSubmit(e)} className="flex flex-wrap items-end gap-3" noValidate>
        <label className="flex flex-col text-sm">
          Título de la oferta
          <input
            value={title}
            maxLength={OFFER_LIMITS.titleMax}
            onChange={(e) => setTitle(e.target.value)}
            className={`${INPUT} min-w-72`}
          />
        </label>
        <label className="flex items-center gap-2 text-sm">
          <input type="checkbox" checked={fromMappings} onChange={(e) => setFromMappings(e.target.checked)} />
          Armar el kit con los productos principales de las equivalencias
        </label>
        <button
          type="submit"
          disabled={busy}
          className="rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50"
        >
          {busy ? "Creando…" : "Crear oferta"}
        </button>
      </form>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}
