import type { OfferCard, PublicOfferItem } from "@/lib/marketplace";
import { CATEGORIES, CATEGORY_LABELS } from "@/lib/school-lists";

/** Frase corta de cobertura: qué parte de la lista trae el kit. */
export function coverageText(
  o: Pick<OfferCard, "mandatoryCovered" | "mandatoryTotal" | "optionalCovered" | "optionalTotal">,
): string {
  let mandatory: string;
  if (o.mandatoryTotal === 0) mandatory = "La lista no tiene artículos obligatorios";
  else if (o.mandatoryCovered === o.mandatoryTotal)
    mandatory =
      o.mandatoryTotal === 1 ? "Trae el artículo obligatorio" : `Trae los ${o.mandatoryTotal} artículos obligatorios`;
  else mandatory = `Trae ${o.mandatoryCovered} de los ${o.mandatoryTotal} obligatorios`;
  return o.optionalTotal > 0 ? `${mandatory} y ${o.optionalCovered} de ${o.optionalTotal} opcionales` : mandatory;
}

/** Barra de cobertura de la lista (decorativa: el texto de al lado dice lo mismo). */
export function CoverageBar({ covered, total }: { covered: number; total: number }) {
  return <progress className="kit-progress" value={covered} max={Math.max(total, 1)} aria-hidden="true" />;
}

function Mark({ included }: { included: boolean }) {
  return included ? (
    <span
      aria-hidden="true"
      className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full bg-pizarron text-white"
    >
      <svg viewBox="0 0 16 16" className="h-4 w-4">
        <path
          d="m3.5 8.5 3 3 6-7"
          fill="none"
          stroke="currentColor"
          strokeWidth="2.4"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    </span>
  ) : (
    <span
      aria-hidden="true"
      className="mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-full border-2 border-dashed border-slate-300 text-slate-400"
    >
      <svg viewBox="0 0 16 16" className="h-3.5 w-3.5">
        <path d="M4 8h8" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" />
      </svg>
    </span>
  );
}

/**
 * Qué incluye el kit: lo principal de la oferta. Agrupado por categoría; cada fila muestra primero el producto que
 * entrega la librería y debajo a qué artículo de la lista responde. Lo que no trae queda marcado.
 */
export function KitContents({ offer, items }: { offer: OfferCard; items: PublicOfferItem[] }) {
  const groups = CATEGORIES.map((category) => ({
    category,
    items: items.filter((i) => i.category === category),
  })).filter((g) => g.items.length > 0);

  return (
    <section aria-labelledby="kit" className="overflow-hidden rounded-xl border border-slate-200 bg-white">
      <header className="space-y-2 border-b border-slate-200 p-5 sm:p-6">
        <h2 id="kit" className="text-2xl sm:text-3xl">
          Qué incluye el kit
        </h2>
        <p className="text-slate-700">{coverageText(offer)}.</p>
        <CoverageBar covered={offer.mandatoryCovered} total={offer.mandatoryTotal} />
      </header>
      {groups.map((group) => (
        <div key={group.category}>
          <h3 className="bg-slate-50 px-5 py-2 text-sm font-semibold text-slate-700 sm:px-6">
            {CATEGORY_LABELS[group.category]}
          </h3>
          <ul aria-label={`${CATEGORY_LABELS[group.category]} del kit`}>
            {group.items.map((item) => {
              const p = item.product;
              return (
                <li
                  key={item.position}
                  className="flex gap-3 border-t border-slate-100 px-5 py-3.5 first:border-t-0 sm:px-6"
                >
                  <Mark included={!!p} />
                  <div className="min-w-0 flex-1">
                    {p ? (
                      <p className="text-[1.05rem] leading-snug">
                        <span className="font-bold text-grafito">{p.name}</span>
                        {p.brand && <span className="text-slate-600"> {p.brand}</span>}
                        <span className="ml-2 whitespace-nowrap rounded bg-slate-100 px-1.5 py-0.5 text-sm font-semibold tabular-nums text-slate-700">
                          × {p.quantity}
                        </span>
                      </p>
                    ) : (
                      <p className="font-semibold text-slate-600">No incluido</p>
                    )}
                    <p className="text-sm text-slate-600">
                      Lista: {item.description} (pide {item.requestedQuantity})
                      {!item.mandatory && (
                        <span className="ml-2 rounded-full border border-slate-300 px-2 text-xs">Opcional</span>
                      )}
                    </p>
                    {item.notes && <p className="text-sm text-slate-600">{item.notes}</p>}
                    {p && p.substitutes.length > 0 && (
                      <p className="text-sm text-slate-600">
                        Puede reemplazarse por:{" "}
                        {p.substitutes.map((s) => (s.brand ? `${s.name} (${s.brand})` : s.name)).join(", ")}
                      </p>
                    )}
                  </div>
                </li>
              );
            })}
          </ul>
        </div>
      ))}
    </section>
  );
}
