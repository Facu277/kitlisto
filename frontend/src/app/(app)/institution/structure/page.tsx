import type { Metadata } from "next";
import { AcademicStructure } from "@/components/AcademicStructure";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Ciclos y grados · KitListo" };

export default function StructurePage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Ciclos y grados</h1>
      <RequireKind kind="INSTITUTION">
        <AcademicStructure />
      </RequireKind>
    </section>
  );
}
