"use client";

import Link from "next/link";
import { useSession } from "@/components/SessionGate";
import { isInstitution, isVerified, roleLabel } from "@/lib/session";

const PRIMARY = "inline-block rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800";
const SECONDARY = "inline-block rounded-md border border-slate-300 px-4 py-2 font-medium hover:bg-slate-100";

export default function HomePage() {
  const me = useSession();
  const institution = isInstitution(me);
  return (
    <section>
      <h1 className="mb-2 text-2xl font-semibold">Hola, {me.displayName}</h1>
      <p className="mb-6 text-slate-600">
        Estás trabajando en <span className="font-medium">{me.tenant.name}</span> como {roleLabel(me.role)}.
      </p>
      {institution && !isVerified(me) && (
        <p role="note" className="mb-6 rounded-md border border-amber-300 bg-amber-50 p-3 text-amber-900">
          Tu institución todavía no está verificada. Podés preparar las listas, pero no publicarlas hasta que la
          plataforma la verifique.
        </p>
      )}
      <div className="flex flex-wrap gap-3">
        {institution ? (
          <>
            <Link href="/institution/lists" className={PRIMARY}>
              Ver listas
            </Link>
            <Link href="/institution/structure" className={SECONDARY}>
              Ciclos y grados
            </Link>
          </>
        ) : (
          <>
            <Link href="/catalog" className={PRIMARY}>
              Ver catálogo
            </Link>
            <Link href="/school-lists" className={SECONDARY}>
              Listas escolares publicadas
            </Link>
          </>
        )}
      </div>
    </section>
  );
}
