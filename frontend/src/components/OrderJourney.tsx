import { ORDER_STATUS_LABELS, type OrderStatus } from "@/lib/orders";
import styles from "./OrderJourney.module.css";

export const JOURNEY_STOPS = ["Pedido hecho", "Confirmado", "En preparación", "Listo para retirar", "Entregado"];

const STOPPED: Partial<Record<OrderStatus, string>> = {
  CANCELLED: "Cancelado",
  EXPIRED: "Vencido",
  REJECTED: "Rechazado",
};

/** Parada del recorrido en la que está el pedido (0 = recién hecho, 4 = entregado). */
export function journeyStep(status: OrderStatus): number {
  switch (status) {
    case "CONFIRMED":
      return 1;
    case "PREPARING":
      return 2;
    case "READY_FOR_PICKUP":
      return 3;
    case "COMPLETED":
      return 4;
    default:
      return 0;
  }
}

/**
 * Recorrido del pedido: la línea se dibuja hasta la parada actual y la caja del kit viaja hasta ella; las paradas
 * cumplidas reciben un sello. Si el pedido se cancela, vence o se rechaza, cae un sello rojo y el recorrido se apaga.
 * Cuando el estado cambia, la caja se mueve desde donde estaba (transiciones CSS, sin estilos inline).
 */
export function OrderJourney({ status }: { status: OrderStatus }) {
  const step = journeyStep(status);
  const stopped = STOPPED[status];
  return (
    <section aria-labelledby="journey-title" className="rounded-lg border border-slate-200 bg-white p-4 sm:p-5">
      <h2 id="journey-title" className="mb-1 text-lg font-semibold">
        Recorrido del pedido
      </h2>
      <p className="mb-4 text-sm text-slate-600">
        {stopped
          ? `El pedido quedó ${ORDER_STATUS_LABELS[status].toLowerCase()} y no sigue avanzando.`
          : `Paso ${step + 1} de ${JOURNEY_STOPS.length}: ${ORDER_STATUS_LABELS[status]}.`}
      </p>
      <div className={styles.track} data-step={step} data-stopped={stopped ? "true" : undefined}>
        <div className={styles.rail} aria-hidden="true">
          <div className={styles.fill} />
        </div>
        {!stopped && (
          <div className={styles.box} aria-hidden="true">
            <svg viewBox="0 0 32 32" className={styles.boxIcon}>
              <path d="M11 9.5a5 5 0 0 1 10 0" fill="none" stroke="#1d3277" strokeWidth="2.4" strokeLinecap="round" />
              <rect x="5" y="9" width="22" height="19" rx="4" fill="#233d91" />
              <path
                d="m11 18.5 3.6 3.6L21.5 15"
                fill="none"
                stroke="#f4b723"
                strokeWidth="2.8"
                strokeLinecap="round"
                strokeLinejoin="round"
              />
            </svg>
          </div>
        )}
        <ol className={styles.stops}>
          {JOURNEY_STOPS.map((label, i) => {
            const done = !stopped && i < step;
            const current = !stopped && i === step;
            return (
              <li
                key={label}
                className={`${styles.stop} ${done ? styles.done : ""} ${current ? styles.current : ""}`}
                aria-current={current ? "step" : undefined}
              >
                <span className={styles.dot} aria-hidden="true">
                  {done && (
                    <svg viewBox="0 0 16 16" className={styles.seal}>
                      <path
                        d="m3.5 8.5 3 3 6-7"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2.6"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      />
                    </svg>
                  )}
                </span>
                <span className={styles.label}>
                  {label}
                  {done && <span className="sr-only"> (cumplido)</span>}
                </span>
              </li>
            );
          })}
        </ol>
        {stopped && (
          <p className={styles.stamp} aria-hidden="true">
            {stopped}
          </p>
        )}
      </div>
    </section>
  );
}
