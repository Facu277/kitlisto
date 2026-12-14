import type { Metadata } from "next";
import { PublishedListWithMappingsView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Lista escolar · KitListo" };

export default async function PublishedListPage({ params }: { params: Promise<{ versionId: string }> }) {
  const { versionId } = await params;
  return (
    <RequireKind kind="BOOKSTORE">
      <PublishedListWithMappingsView versionId={versionId} />
    </RequireKind>
  );
}
