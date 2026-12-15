import type { Metadata } from "next";
import { BookstorePlanPanel } from "@/components/Plans";
import { RequireKind } from "@/components/RequireKind";

export const metadata: Metadata = { title: "Plan · KitListo" };

export default function PlanPage() {
  return (
    <section>
      <h1 className="mb-4 text-2xl font-semibold">Plan</h1>
      <RequireKind kind="BOOKSTORE">
        <BookstorePlanPanel />
      </RequireKind>
    </section>
  );
}
