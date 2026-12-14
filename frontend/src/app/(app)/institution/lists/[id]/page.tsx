import type { Metadata } from "next";
import { RequireKind } from "@/components/RequireKind";
import { SchoolListEditor } from "@/components/SchoolListEditor";

export const metadata: Metadata = { title: "Editar lista · KitListo" };

export default async function InstitutionListPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <RequireKind kind="INSTITUTION">
      <SchoolListEditor listId={id} />
    </RequireKind>
  );
}
