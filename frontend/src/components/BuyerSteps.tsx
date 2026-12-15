"use client";

import { usePathname } from "next/navigation";
import { Steps } from "./Steps";

export const BUYER_STEPS = [
  { label: "Buscá la escuela", hint: "Por nombre", href: "/kits" },
  { label: "Elegí la lista", hint: "La del grado" },
  { label: "Compará kits", hint: "Precio y retiro" },
  { label: "Reservá", hint: "Sin crear cuenta" },
  { label: "Retirá", hint: "En la librería" },
];

/** Paso del recorrido del comprador según la página del portal. */
export function buyerStepFor(pathname: string): number {
  if (pathname.startsWith("/kits/institucion/")) return 1;
  if (pathname.startsWith("/kits/lista/") || pathname.startsWith("/kits/comparar")) return 2;
  if (pathname.startsWith("/kits/oferta/")) return 3;
  if (pathname.startsWith("/kits/pedido")) return 4;
  if (pathname.startsWith("/kits/consulta")) return -1;
  return 0;
}

export function BuyerSteps() {
  const current = buyerStepFor(usePathname() ?? "/kits");
  if (current < 0) return null;
  return <Steps steps={BUYER_STEPS} current={current} label="Pasos para conseguir tu kit" compact />;
}
