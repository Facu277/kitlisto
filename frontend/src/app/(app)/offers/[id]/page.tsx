import type { Metadata } from "next";
import { OfferEditorView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Oferta · KitListo" };

export default async function OfferPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <RequireKind kind="BOOKSTORE">
      <OfferEditorView offerId={id} />
    </RequireKind>
  );
}
