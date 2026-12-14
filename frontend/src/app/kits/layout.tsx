import Link from "next/link";
import type { ReactNode } from "react";

/** Portal público: sin sesión. La autorización y la visibilidad las decide siempre el backend. */
export default function KitsLayout({ children }: { children: ReactNode }) {
  return (
    <div className="min-h-screen">
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-5xl items-center justify-between gap-4 px-4 py-3">
          <Link href="/kits" className="text-lg font-semibold">
            KitListo · Kits escolares
          </Link>
          <Link href="/login" className="text-sm text-sky-800 underline">
            Ingresar (librerías e instituciones)
          </Link>
        </div>
      </header>
      <main className="mx-auto max-w-5xl px-4 py-6">{children}</main>
    </div>
  );
}
