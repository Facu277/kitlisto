import type { Metadata } from "next";
import { OrdersView } from "@/components/BookstoreViews";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Pedidos · KitListo" };

export default function OrdersPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Pedidos</h1>
      <RequireKind kind="BOOKSTORE">
        <OrdersView />
      </RequireKind>
    </section>
  );
}
