import type { Metadata } from "next";
import { connection } from "next/server";
import { Suspense, type ReactNode } from "react";
import { ScrollToTop } from "@/components/ScrollToTop";
import "@fontsource-variable/atkinson-hyperlegible-next";
import "@fontsource-variable/bricolage-grotesque";
import "./globals.css";

export const metadata: Metadata = {
  title: "KitListo",
  description: "Del listado escolar al kit: compará ofertas de librerías y reservá el kit de útiles.",
  robots: { index: false, follow: false },
};

export default async function RootLayout({ children }: { children: ReactNode }) {
  // Renderizado dinámico: la CSP usa un nonce por solicitud (src/proxy.ts), incompatible con HTML estático.
  await connection();
  return (
    <html lang="es-AR">
      <body>
        {/* useSearchParams necesita un límite de Suspense; no muestra nada. */}
        <Suspense fallback={null}>
          <ScrollToTop />
        </Suspense>
        {children}
      </body>
    </html>
  );
}
