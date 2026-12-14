"use client";

import Link from "next/link";
import type { ReactNode } from "react";
import type { TenantKind } from "@/lib/session";
import { useSession } from "./SessionGate";

/**
 * Muestra la sección solo al tipo de cuenta que corresponde. Es una ayuda de interfaz: quien autoriza es el
 * backend (responde 403 a una librería en rutas de institución y viceversa).
 */
export function RequireKind({ kind, children }: { kind: TenantKind; children: ReactNode }) {
  const me = useSession();
  if (me.tenant.kind !== kind) {
    return (
      <div role="alert" className="rounded-lg border border-slate-200 bg-white p-6">
        <p className="mb-3 text-slate-700">Esta sección no está disponible para tu cuenta.</p>
        <Link href="/" className="text-sky-700 hover:underline">
          Volver al inicio
        </Link>
      </div>
    );
  }
  return <>{children}</>;
}
