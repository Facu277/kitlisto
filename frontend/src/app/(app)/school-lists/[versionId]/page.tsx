import type { Metadata } from "next";
import { PublishedListView } from "@/components/PublishedLists";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Lista escolar · KitListo" };

export default async function PublishedListPage({ params }: { params: Promise<{ versionId: string }> }) {
  const { versionId } = await params;
  return (
    <RequireKind kind="BOOKSTORE">
      <PublishedListView versionId={versionId} />
    </RequireKind>
  );
}
