"use client";

import Link from "next/link";
import { useSession } from "@/components/SessionGate";
import { roleLabel } from "@/lib/session";

export default function HomePage() {
  const me = useSession();
  return (
    <section>
      <h1 className="mb-2 text-2xl font-semibold">Hola, {me.displayName}</h1>
      <p className="mb-6 text-slate-600">
        Estás trabajando en <span className="font-medium">{me.tenant.name}</span> como {roleLabel(me.role)}.
      </p>
      <Link href="/catalog" className="inline-block rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800">
        Ver catálogo
      </Link>
    </section>
  );
}
