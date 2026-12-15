import Link from "next/link";
import type { ReactNode } from "react";
import { BrandLink } from "@/components/Brand";
import { BuyerSteps } from "@/components/BuyerSteps";

/** Portal público: sin sesión. La autorización y la visibilidad las decide siempre el backend. */
export default function KitsLayout({ children }: { children: ReactNode }) {
  return (
    <div className="min-h-screen">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-6xl flex-wrap items-center justify-between gap-3 px-4 py-3">
          <BrandLink href="/kits" area="Kits escolares" />
          <Link href="/login" className="text-sm font-medium text-sky-800 underline underline-offset-4">
            Ingresar (librerías e instituciones)
          </Link>
        </div>
        <div className="mx-auto max-w-6xl px-4 pb-4 pt-2">
          <BuyerSteps />
        </div>
      </header>
      <main className="mx-auto max-w-6xl px-4 py-8">{children}</main>
    </div>
  );
}
