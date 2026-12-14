import type { Metadata } from "next";
import { InstitutionSearch } from "@/components/Marketplace";

export const metadata: Metadata = { title: "Kits escolares · KitListo" };

export default function KitsPage() {
  return (
    <section className="space-y-4">
      <h1 className="text-2xl font-semibold">Encontrá el kit de tu lista escolar</h1>
      <p className="text-slate-600">Buscá la institución, elegí el grado y compará las ofertas de las librerías.</p>
      <InstitutionSearch />
    </section>
  );
}
