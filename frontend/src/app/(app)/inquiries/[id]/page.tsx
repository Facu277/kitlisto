import type { Metadata } from "next";
import { BookstoreInquiryPanel } from "@/components/Inquiries";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Consulta · KitListo" };

export default async function InquiryPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <RequireKind kind="BOOKSTORE">
      <BookstoreInquiryPanel inquiryId={id} />
    </RequireKind>
  );
}
