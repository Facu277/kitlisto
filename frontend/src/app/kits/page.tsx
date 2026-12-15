import type { Metadata } from "next";
import { ListToKit } from "@/components/ListToKit";
import { InstitutionSearch } from "@/components/Marketplace";

export const metadata: Metadata = { title: "Kits escolares · KitListo" };

export default function KitsPage() {
  return (
    <div className="space-y-10">
      <section className="grid items-center gap-8 md:grid-cols-[1.1fr_1fr]">
        <div className="space-y-4">
          <h1 className="font-display text-4xl leading-[1.05] sm:text-5xl">Encontrá el kit de tu lista escolar</h1>
          <p className="max-w-[46ch] text-lg text-slate-700">
            Las librerías arman el kit con la lista oficial del grado. Compará precios y lugar de retiro, y reservalo
            sin crear una cuenta.
          </p>
        </div>
        <ListToKit className="mx-auto max-w-xs sm:max-w-md md:max-w-none" />
      </section>
      <section aria-labelledby="buscar" className="space-y-4 rounded-xl border border-slate-200 bg-white p-5 sm:p-6">
        <h2 id="buscar" className="text-2xl">
          ¿En qué escuela es la lista?
        </h2>
        <p className="text-slate-600">Escribí el nombre de la institución. Después vas a elegir el grado.</p>
        <InstitutionSearch />
      </section>
    </div>
  );
}
