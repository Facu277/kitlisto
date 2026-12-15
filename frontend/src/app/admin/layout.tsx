import type { Metadata } from "next";
import type { ReactNode } from "react";
import { AdminGate } from "@/components/Admin";

export const metadata: Metadata = { title: "Administración · KitListo", robots: { index: false, follow: false } };

export default function AdminLayout({ children }: { children: ReactNode }) {
  return <AdminGate>{children}</AdminGate>;
}
