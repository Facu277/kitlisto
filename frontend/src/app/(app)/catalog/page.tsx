import type { Metadata } from "next";
import { ProductList } from "@/components/ProductList";

export const metadata: Metadata = { title: "Catálogo · KitListo" };

export default function CatalogPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Catálogo</h1>
      <ProductList />
    </section>
  );
}
