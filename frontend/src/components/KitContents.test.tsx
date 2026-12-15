import { render, screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { OfferCard, PublicOfferItem } from "@/lib/marketplace";
import { KitContents, coverageText } from "./KitContents";

const cover = (mc: number, mt: number, oc = 0, ot = 0) => ({
  mandatoryCovered: mc,
  mandatoryTotal: mt,
  optionalCovered: oc,
  optionalTotal: ot,
});

describe("KitContents", () => {
  it("resume la cobertura de la lista en lenguaje simple", () => {
    expect(coverageText(cover(12, 12))).toBe("Trae los 12 artículos obligatorios");
    expect(coverageText(cover(1, 1))).toBe("Trae el artículo obligatorio");
    expect(coverageText(cover(10, 12, 1, 3))).toBe("Trae 10 de los 12 obligatorios y 1 de 3 opcionales");
    expect(coverageText(cover(0, 0))).toBe("La lista no tiene artículos obligatorios");
  });

  it("agrupa por categoría, muestra primero el producto y marca lo que no trae", () => {
    const items: PublicOfferItem[] = [
      {
        position: 1,
        category: "ARTE",
        description: "Témperas x6",
        requestedQuantity: 1,
        mandatory: true,
        notes: null,
        product: { name: "Témperas ficticias", brand: "Marca Ficticia", quantity: 1, substitutes: [] },
      },
      {
        position: 2,
        category: "CUADERNOS",
        description: "Cuaderno 48 hojas",
        requestedQuantity: 2,
        mandatory: false,
        notes: null,
        product: null,
      },
    ];
    const offer = { ...cover(1, 1, 0, 1) } as OfferCard;
    render(<KitContents offer={offer} items={items} />);

    const kit = screen.getByRole("region", { name: "Qué incluye el kit" });
    expect(within(kit).getByText("Trae el artículo obligatorio y 0 de 1 opcionales.")).toBeInTheDocument();
    const arte = within(kit).getByRole("list", { name: "Arte del kit" });
    expect(within(arte).getByText("Témperas ficticias")).toBeInTheDocument();
    expect(within(arte).getByText("Lista: Témperas x6 (pide 1)")).toBeInTheDocument();
    const cuadernos = within(kit).getByRole("list", { name: "Cuadernos del kit" });
    expect(within(cuadernos).getByText("No incluido")).toBeInTheDocument();
    expect(within(cuadernos).getByText("Opcional")).toBeInTheDocument();
  });
});
