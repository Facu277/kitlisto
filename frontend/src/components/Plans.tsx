"use client";

import { useEffect, useState } from "react";
import { errorMessage } from "@/lib/errors";
import {
  PLAN_LABELS,
  SIMULATION_NOTICE,
  bookstorePlan,
  commissionReport,
  formatArs,
  type CommissionReport,
  type PlanSummary,
} from "@/lib/plans";
import { TIME_ZONE } from "@/lib/time";

const INPUT =
  "rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30";

function monthLabel(month: string): string {
  const [year, m] = month.split("-").map(Number);
  if (!year || !m) return month;
  return new Date(Date.UTC(year, m - 1, 15)).toLocaleDateString("es-AR", {
    month: "long",
    year: "numeric",
    timeZone: "UTC",
  });
}

/** Plan de la librería (solo OWNER): uso del límite de ofertas, pago online y comisión simulada del mes. */
export function BookstorePlanPanel() {
  const [data, setData] = useState<PlanSummary | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    bookstorePlan()
      .then((result) => {
        if (active) setData(result);
      })
      .catch((err: unknown) => {
        if (active) setError(errorMessage(err, "No pudimos cargar el plan."));
      });
    return () => {
      active = false;
    };
  }, []);

  if (error) {
    return (
      <p role="alert" className="text-red-700">
        {error}
      </p>
    );
  }
  if (!data) {
    return (
      <p role="status" className="text-slate-600">
        Cargando plan…
      </p>
    );
  }
  const { usage } = data;
  const full = usage.limit !== null && usage.visibleOffers >= usage.limit;
  return (
    <div className="space-y-4">
      <section className="space-y-2 rounded-lg border border-slate-200 bg-white p-4">
        <h2 className="font-semibold">Plan {PLAN_LABELS[usage.plan]}</h2>
        <p>
          Ofertas publicadas:{" "}
          <strong>
            {usage.visibleOffers}
            {usage.limit !== null ? ` de ${usage.limit}` : " (sin límite)"}
          </strong>
        </p>
        {full && (
          <p className="text-sm text-amber-800">
            Llegaste al límite del plan: para publicar otra oferta, pausá o archivá una publicada.
          </p>
        )}
        <p>Pago online: {data.onlinePayments ? "disponible" : "no incluido en este plan"}</p>
        <p className="text-sm text-slate-600">
          El plan lo cambia la administración de KitListo a pedido de la librería.
        </p>
      </section>
      <section className="space-y-2 rounded-lg border border-slate-200 bg-white p-4">
        <h2 className="font-semibold">Comisión simulada de {monthLabel(data.month)}</h2>
        <p className="text-sm text-slate-600">
          {data.commissionPercent}% sobre los pagos online aprobados (los reembolsados no cuentan).
        </p>
        <dl className="grid gap-2 text-sm sm:grid-cols-3">
          <div>
            <dt className="text-slate-600">Pagos online</dt>
            <dd className="text-lg font-semibold">{data.commission.payments}</dd>
          </div>
          <div>
            <dt className="text-slate-600">Cobrado</dt>
            <dd className="text-lg font-semibold">{formatArs(data.commission.collected)}</dd>
          </div>
          <div>
            <dt className="text-slate-600">Comisión simulada</dt>
            <dd className="text-lg font-semibold">{formatArs(data.commission.commission)}</dd>
          </div>
        </dl>
        <p className="text-xs text-slate-600">{SIMULATION_NOTICE}</p>
      </section>
    </div>
  );
}

function currentMonth(): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: TIME_ZONE,
    year: "numeric",
    month: "2-digit",
  }).formatToParts(new Date());
  const year = parts.find((p) => p.type === "year")?.value ?? "";
  const month = parts.find((p) => p.type === "month")?.value ?? "";
  return `${year}-${month}`;
}

/** Reporte del admin: comisión simulada por librería en un mes. Solo montos y cantidades. */
export function CommissionReportPanel() {
  const [month, setMonth] = useState(currentMonth);
  const [data, setData] = useState<CommissionReport | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    commissionReport(month)
      .then((result) => {
        if (!active) return;
        setError(null);
        setData(result);
      })
      .catch((err: unknown) => {
        if (active) setError(errorMessage(err, "No pudimos cargar el reporte."));
      });
    return () => {
      active = false;
    };
  }, [month]);

  return (
    <section aria-labelledby="commissions-title" className="space-y-4">
      <div>
        <h1 id="commissions-title" className="text-xl font-semibold">
          Comisiones simuladas
        </h1>
        <p className="text-sm text-slate-600">{SIMULATION_NOTICE}</p>
      </div>
      <div>
        <label htmlFor="commission-month" className="mb-1 block text-xs font-medium">
          Mes
        </label>
        <input
          id="commission-month"
          type="month"
          value={month}
          onChange={(e) => e.target.value && setMonth(e.target.value)}
          className={INPUT}
        />
      </div>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      {!data && !error && (
        <p role="status" className="text-slate-600">
          Cargando reporte…
        </p>
      )}
      {data && (
        <>
          <p className="text-sm">
            Tasa vigente: {data.currentRate}% · {data.payments} pagos online aprobados · cobrado{" "}
            {formatArs(data.collected)} · comisión simulada <strong>{formatArs(data.commission)}</strong>
          </p>
          {data.accounts.length === 0 ? (
            <p className="text-slate-600">No hubo pagos online aprobados en {monthLabel(data.month)}.</p>
          ) : (
            <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
              <table className="w-full text-left text-sm">
                <thead className="bg-slate-50 text-xs uppercase text-slate-600">
                  <tr>
                    <th className="px-3 py-2">Librería</th>
                    <th className="px-3 py-2">Plan</th>
                    <th className="px-3 py-2">Pagos</th>
                    <th className="px-3 py-2">Cobrado</th>
                    <th className="px-3 py-2">Comisión simulada</th>
                  </tr>
                </thead>
                <tbody>
                  {data.accounts.map((a) => (
                    <tr key={a.accountId} className="border-t border-slate-100">
                      <td className="px-3 py-2">{a.accountName ?? "—"}</td>
                      <td className="px-3 py-2">{a.plan ? PLAN_LABELS[a.plan] : "—"}</td>
                      <td className="px-3 py-2">{a.payments}</td>
                      <td className="px-3 py-2">{formatArs(a.collected)}</td>
                      <td className="px-3 py-2">{formatArs(a.commission)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </>
      )}
    </section>
  );
}
