import type { Metadata } from "next";
import { OrderDetailView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Pedido · KitListo" };

export default async function OrderPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return (
    <RequireKind kind="BOOKSTORE">
      <OrderDetailView orderId={id} />
    </RequireKind>
  );
}
