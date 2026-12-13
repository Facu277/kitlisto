import type { Metadata } from "next";
import { connection } from "next/server";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: "KitListo",
  description: "Gestión de catálogo para librerías",
  robots: { index: false, follow: false },
};

export default async function RootLayout({ children }: { children: ReactNode }) {
  // Renderizado dinámico: la CSP usa un nonce por solicitud (src/proxy.ts), incompatible con HTML estático.
  await connection();
  return (
    <html lang="es-AR">
      <body>{children}</body>
    </html>
  );
}
