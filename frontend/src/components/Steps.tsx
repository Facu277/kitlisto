import Link from "next/link";

export interface Step {
  label: string;
  /** Explicación corta de qué se hace en el paso. */
  hint?: string;
  /** Enlace al paso (solo si se puede ir directo). */
  href?: string;
}

/**
 * Pasos numerados de un recorrido. `current` es el índice del paso actual (0 = el primero); los anteriores se
 * marcan como hechos. Con `current = -1` es una guía: todos quedan numerados y enlazados, sin estado.
 * En celular los pasos van en columna; desde sm, en fila.
 */
const GRID_COLS: Record<number, string> = { 3: "grid-cols-3", 4: "grid-cols-4", 5: "grid-cols-5" };

export function Steps({
  steps,
  current,
  label,
  compact = false,
}: {
  steps: Step[];
  current: number;
  label: string;
  /** En celular, mostrar solo el paso actual y una barra de avance (la lista completa queda para lectores). */
  compact?: boolean;
}) {
  return (
    <nav aria-label={label}>
      {compact && current >= 0 && (
        // En celular, un recorrido con estado se resume en una línea con barra de avance.
        <div className="sm:hidden" aria-hidden="true">
          <p className="flex items-baseline justify-between gap-3 text-sm">
            <span className="font-bold text-grafito">{steps[current]?.label}</span>
            <span className="shrink-0 text-slate-600">
              Paso {current + 1} de {steps.length}
            </span>
          </p>
          <div className="mt-1.5">
            <div className={`grid gap-1 ${GRID_COLS[steps.length] ?? "grid-cols-5"}`}>
              {steps.map((step, i) => (
                <span
                  key={step.label}
                  className={`h-1.5 rounded-full ${i < current ? "bg-pizarron" : i === current ? "bg-lapiz" : "bg-slate-200"}`}
                />
              ))}
            </div>
          </div>
        </div>
      )}
      <ol
        className={`${compact && current >= 0 ? "sr-only sm:not-sr-only sm:grid" : "grid"} gap-0 sm:auto-cols-fr sm:grid-flow-col sm:gap-3`}
      >
        {steps.map((step, i) => {
          const done = current >= 0 && i < current;
          const active = i === current;
          const content = (
            <>
              <span
                aria-hidden="true"
                className={[
                  "relative z-10 flex h-8 w-8 shrink-0 items-center justify-center rounded-full border-2 font-display text-sm font-bold",
                  done
                    ? "border-pizarron bg-pizarron text-white"
                    : active
                      ? "border-grafito bg-lapiz text-grafito"
                      : "border-slate-300 bg-white text-slate-600",
                ].join(" ")}
              >
                {done ? (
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
                ) : (
                  i + 1
                )}
              </span>
              <span className="min-w-0 pb-4 sm:pb-0">
                <span className={`block leading-snug ${active ? "font-bold text-grafito" : "font-medium"}`}>
                  {step.label}
                  {done && <span className="sr-only"> (hecho)</span>}
                </span>
                {step.hint && <span className="block text-sm text-slate-600">{step.hint}</span>}
              </span>
            </>
          );
          const row = "relative flex gap-3 sm:flex-col sm:gap-2";
          return (
            <li
              key={step.label}
              aria-current={active ? "step" : undefined}
              className={[
                row,
                // Conector: vertical en celular (debajo del número), horizontal desde sm (a la derecha del número).
                i < steps.length - 1
                  ? `before:absolute before:left-[15px] before:top-8 before:bottom-0 before:w-0.5 sm:before:left-10 sm:before:right-0 sm:before:top-[15px] sm:before:bottom-auto sm:before:h-0.5 sm:before:w-auto ${done ? "before:bg-pizarron" : "before:bg-slate-300"}`
                  : "",
              ].join(" ")}
            >
              {step.href && !active ? (
                <Link href={step.href} className="flex gap-3 rounded-md hover:text-tinta sm:flex-col sm:gap-2">
                  {content}
                </Link>
              ) : (
                content
              )}
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
