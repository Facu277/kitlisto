import type { Metadata } from "next";
import { CatalogImportView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Importar catálogo · KitListo" };

export default function CatalogImportPage() {
  return (
    <section>
      <h1 className="mb-2 text-2xl font-semibold">Importar catálogo</h1>
      <p className="mb-4 text-slate-600">Creá o actualizá productos en bloque desde un archivo CSV.</p>
      <RequireKind kind="BOOKSTORE">
        <CatalogImportView />
      </RequireKind>
    </section>
  );
}
