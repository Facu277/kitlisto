import { apiRequest } from "@/lib/api";

/** Planes simulados (Fase 6c). No hay cobros: el plan solo limita funciones y la comisión es un cálculo de reporte. */

export type Plan = "BASICO" | "PRO";

export const PLAN_LABELS: Record<Plan, string> = { BASICO: "Básico", PRO: "Pro" };

export const SIMULATION_NOTICE = "Simulación: KitListo no cobra ni factura comisiones en esta versión.";

export interface CommissionTotals {
  payments: number;
  collected: string;
  commission: string;
}

export interface PlanSummary {
  usage: { plan: Plan; visibleOffers: number; limit: number | null };
  onlinePayments: boolean;
  commissionPercent: string;
  /** AAAA-MM, hora de Argentina. */
  month: string;
  commission: CommissionTotals;
}

export interface AccountCommission extends CommissionTotals {
  accountId: string;
  accountName: string | null;
  plan: Plan | null;
}

export interface CommissionReport extends CommissionTotals {
  month: string;
  currentRate: string;
  accounts: AccountCommission[];
}

export function bookstorePlan(): Promise<PlanSummary> {
  return apiRequest<PlanSummary>("GET", "/bookstore/plan");
}

export function commissionReport(month: string): Promise<CommissionReport> {
  return apiRequest<CommissionReport>("GET", `/admin/commissions${month ? `?month=${encodeURIComponent(month)}` : ""}`);
}

export function changeTenantPlan(id: string, plan: Plan, reason: string, note: string) {
  return apiRequest<unknown>("POST", `/admin/tenants/${encodeURIComponent(id)}/plan`, {
    plan,
    reason,
    note: note.trim() || null,
  });
}

export function formatArs(value: string | number): string {
  const amount = typeof value === "number" ? value : Number(value);
  return Number.isFinite(amount)
    ? amount.toLocaleString("es-AR", { style: "currency", currency: "ARS", minimumFractionDigits: 2 })
    : "—";
}
