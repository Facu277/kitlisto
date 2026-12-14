import type { Metadata } from "next";
import { OffersView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Ofertas · KitListo" };

export default function OffersPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Ofertas</h1>
      <RequireKind kind="BOOKSTORE">
        <OffersView />
      </RequireKind>
    </section>
  );
}
