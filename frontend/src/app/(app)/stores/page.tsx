import type { Metadata } from "next";
import { StoresView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Sucursales · KitListo" };

export default function StoresPage() {
  return (
    <section>
      <h1 className="mb-2 text-2xl font-semibold">Sucursales</h1>
      <p className="mb-4 text-slate-600">Lugares donde los clientes retiran los kits.</p>
      <RequireKind kind="BOOKSTORE">
        <StoresView />
      </RequireKind>
    </section>
  );
}
