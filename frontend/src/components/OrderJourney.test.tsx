import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { OrderJourney, journeyStep } from "./OrderJourney";

describe("OrderJourney", () => {
  it("ubica cada estado en su parada del recorrido", () => {
    expect(journeyStep("AWAITING_DEPOSIT")).toBe(0);
    expect(journeyStep("REQUESTED")).toBe(0);
    expect(journeyStep("CONFIRMED")).toBe(1);
    expect(journeyStep("PREPARING")).toBe(2);
    expect(journeyStep("READY_FOR_PICKUP")).toBe(3);
    expect(journeyStep("COMPLETED")).toBe(4);
  });

  it("marca las paradas cumplidas y la actual, y lo dice en texto", () => {
    render(<OrderJourney status="PREPARING" />);
    expect(screen.getByText("Paso 3 de 5: En preparación.")).toBeInTheDocument();
    const current = screen.getByRole("listitem", { current: "step" });
    expect(current).toHaveTextContent("En preparación");
    expect(screen.getAllByText("(cumplido)")).toHaveLength(2);
  });

  it("un pedido cancelado no tiene parada actual y explica que no avanza", () => {
    render(<OrderJourney status="CANCELLED" />);
    expect(screen.getByText("El pedido quedó cancelado y no sigue avanzando.")).toBeInTheDocument();
    expect(screen.queryByRole("listitem", { current: "step" })).not.toBeInTheDocument();
  });
});
