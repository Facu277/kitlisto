"use client";

import { Steps, type Step } from "@/components/Steps";
import { useSession } from "@/components/SessionGate";
import { isInstitution, isVerified, roleLabel } from "@/lib/session";

const BOOKSTORE_GUIDE: Step[] = [
  { label: "Cargá tu catálogo", hint: "Productos y precios, a mano o con CSV", href: "/catalog" },
  { label: "Sumá una sucursal", hint: "Dónde se retiran los kits", href: "/stores" },
  { label: "Elegí una lista publicada", hint: "La de cada escuela y grado", href: "/school-lists" },
  { label: "Publicá la oferta", hint: "El kit armado con tu precio", href: "/offers" },
  { label: "Atendé los pedidos", hint: "Confirmá, prepará y entregá", href: "/orders" },
];

const INSTITUTION_GUIDE: Step[] = [
  { label: "Definí ciclos y grados", hint: "El año lectivo y sus divisiones", href: "/institution/structure" },
  { label: "Armá la lista", hint: "Útiles por categoría", href: "/institution/lists" },
  { label: "Publicala", hint: "Las librerías arman el kit", href: "/institution/lists" },
];

export default function HomePage() {
  const me = useSession();
  const institution = isInstitution(me);
  return (
    <section className="space-y-8">
      <div>
        <h1 className="mb-2 text-3xl sm:text-4xl">Hola, {me.displayName}</h1>
        <p className="text-slate-600">
          Estás trabajando en <span className="font-medium text-grafito">{me.tenant.name}</span> como{" "}
          {roleLabel(me.role)}.
        </p>
      </div>
      {institution && !isVerified(me) && (
        <p role="note" className="rounded-md border border-amber-300 bg-amber-50 p-3 text-amber-900">
          Tu institución todavía no está verificada. Podés preparar las listas, pero no publicarlas hasta que la
          plataforma la verifique.
        </p>
      )}
      <div className="rounded-xl border border-slate-200 bg-white p-5 sm:p-6">
        <h2 className="mb-1 text-xl">{institution ? "Cómo publicar una lista" : "Cómo empezar a vender kits"}</h2>
        <p className="mb-5 text-sm text-slate-600">Seguí los pasos en orden. Cada uno te lleva a su pantalla.</p>
        <Steps
          steps={institution ? INSTITUTION_GUIDE : BOOKSTORE_GUIDE}
          current={-1}
          label={institution ? "Pasos para publicar una lista" : "Pasos para vender kits"}
        />
      </div>
    </section>
  );
}
