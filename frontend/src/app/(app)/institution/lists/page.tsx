import type { Metadata } from "next";
import { RequireKind } from "@/components/RequireKind";
import { SchoolListIndex } from "@/components/SchoolListIndex";

export const metadata: Metadata = { title: "Listas · KitListo" };

export default function InstitutionListsPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Listas escolares</h1>
      <RequireKind kind="INSTITUTION">
        <SchoolListIndex />
      </RequireKind>
    </section>
  );
}
