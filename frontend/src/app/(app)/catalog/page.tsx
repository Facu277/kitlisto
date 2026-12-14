import type { Metadata } from "next";
import { ProductList } from "@/components/ProductList";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Catálogo · KitListo" };

export default function CatalogPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Catálogo</h1>
      <RequireKind kind="BOOKSTORE">
        <ProductList />
      </RequireKind>
    </section>
  );
}
