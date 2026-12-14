import type { Metadata } from "next";
import { PublishedLists } from "@/components/PublishedLists";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Listas escolares · KitListo" };

export default function SchoolListsPage() {
  return (
    <section>
      <h1 className="mb-2 text-2xl font-semibold">Listas escolares publicadas</h1>
      <p className="mb-4 text-slate-600">Versiones vigentes de instituciones verificadas. Solo lectura.</p>
      <RequireKind kind="BOOKSTORE">
        <PublishedLists />
      </RequireKind>
    </section>
  );
}
