import { render, screen } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { buyerStepFor } from "./BuyerSteps";
import { isActive } from "./MainNav";
import { Steps } from "./Steps";

vi.mock("next/navigation", () => ({ usePathname: () => "/kits" }));

const STEPS = [{ label: "Primero", href: "/uno" }, { label: "Segundo" }, { label: "Tercero" }];

describe("Steps", () => {
  it("numera los pasos, marca los hechos y el actual", () => {
    render(<Steps steps={STEPS} current={1} label="Pasos de prueba" />);
    expect(screen.getByRole("navigation", { name: "Pasos de prueba" })).toBeInTheDocument();
    expect(screen.getByRole("listitem", { current: "step" })).toHaveTextContent("Segundo");
    expect(screen.getByText("(hecho)")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: /Primero/ })).toHaveAttribute("href", "/uno");
  });

  it("como guía (sin paso actual) no marca ninguno como hecho", () => {
    render(<Steps steps={STEPS} current={-1} label="Guía" />);
    expect(screen.queryByRole("listitem", { current: "step" })).not.toBeInTheDocument();
    expect(screen.queryByText("(hecho)")).not.toBeInTheDocument();
  });

  it("el portal ubica al comprador en el paso según la página", () => {
    expect(buyerStepFor("/kits")).toBe(0);
    expect(buyerStepFor("/kits/institucion/escuela-ejemplo")).toBe(1);
    expect(buyerStepFor("/kits/lista/abc")).toBe(2);
    expect(buyerStepFor("/kits/comparar")).toBe(2);
    expect(buyerStepFor("/kits/oferta/abc")).toBe(3);
    expect(buyerStepFor("/kits/pedido/token")).toBe(4);
  });

  it("la navegación marca la sección actual, y el inicio solo si es exacto", () => {
    expect(isActive("/orders/123", "/orders", "/")).toBe(true);
    expect(isActive("/orders", "/", "/")).toBe(false);
    expect(isActive("/", "/", "/")).toBe(true);
    expect(isActive("/admin/emails", "/admin", "/admin")).toBe(false);
  });
});
