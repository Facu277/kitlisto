"use client";

import { usePathname, useSearchParams } from "next/navigation";
import { useEffect } from "react";

/**
 * Cada cambio de pantalla (ruta o parámetros) empieza desde arriba. Next solo desplaza hasta el segmento que cambió,
 * así que con una cabecera compartida (por ejemplo, los pasos del portal) la vista podía quedar a mitad de página.
 * También al volver atrás: el navegador no restaura la posición anterior.
 */
export function ScrollToTop() {
  const pathname = usePathname();
  const search = useSearchParams()?.toString() ?? "";

  useEffect(() => {
    if ("scrollRestoration" in window.history) {
      window.history.scrollRestoration = "manual";
    }
  }, []);

  useEffect(() => {
    window.scrollTo({ top: 0, left: 0, behavior: "instant" });
  }, [pathname, search]);

  return null;
}
