import { fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { installFakeFetch, json } from "@/test/fake-fetch";
import { BookstorePlanPanel, CommissionReportPanel } from "./Plans";

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("BookstorePlanPanel", () => {
  it("muestra el uso del límite, que no hay pago online y la comisión simulada del mes", async () => {
    installFakeFetch({
      "GET /api/v1/bookstore/plan": json(200, {
        usage: { plan: "BASICO", visibleOffers: 5, limit: 5 },
        onlinePayments: false,
        commissionPercent: "3.00",
        month: "2026-12",
        commission: { payments: 0, collected: "0.00", commission: "0.00" },
      }),
    });
    render(<BookstorePlanPanel />);

    expect(await screen.findByText("Plan Básico")).toBeInTheDocument();
    expect(screen.getByText("5 de 5")).toBeInTheDocument();
    expect(screen.getByText(/Llegaste al límite del plan/)).toBeInTheDocument();
    expect(screen.getByText(/no incluido en este plan/)).toBeInTheDocument();
    expect(screen.getByText(/no cobra ni factura comisiones/)).toBeInTheDocument();
  });
});

describe("CommissionReportPanel", () => {
  it("lista la comisión por librería y cambia de mes", async () => {
    const { calls } = installFakeFetch({
      "GET /api/v1/admin/commissions?month=2026-12": json(200, {
        month: "2026-12",
        currentRate: "3.00",
        payments: 1,
        collected: "2000.00",
        commission: "60.00",
        accounts: [
          {
            accountId: "00000000-0000-4000-8000-0000000000b1",
            accountName: "Librería Ficticia Centro",
            plan: "PRO",
            payments: 1,
            collected: "2000.00",
            commission: "60.00",
          },
        ],
      }),
      "GET /api/v1/admin/commissions?month=2026-11": json(200, {
        month: "2026-11",
        currentRate: "3.00",
        payments: 0,
        collected: "0.00",
        commission: "0.00",
        accounts: [],
      }),
    });
    vi.useFakeTimers({ toFake: ["Date"], now: new Date("2026-12-15T15:00:00Z") });
    render(<CommissionReportPanel />);
    vi.useRealTimers();

    expect(await screen.findByText("Librería Ficticia Centro")).toBeInTheDocument();
    expect(screen.getByText("Pro")).toBeInTheDocument();
    fireEvent.change(screen.getByLabelText("Mes"), { target: { value: "2026-11" } });
    expect(await screen.findByText(/No hubo pagos online aprobados/)).toBeInTheDocument();
    expect(calls.every((c) => c.method === "GET")).toBe(true);
  });
});
