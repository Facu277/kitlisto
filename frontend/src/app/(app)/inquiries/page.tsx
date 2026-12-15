import type { Metadata } from "next";
import { BookstoreInquiryList } from "@/components/Inquiries";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Consultas · KitListo" };

export default function InquiriesPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Consultas</h1>
      <RequireKind kind="BOOKSTORE">
        <BookstoreInquiryList />
      </RequireKind>
    </section>
  );
}
