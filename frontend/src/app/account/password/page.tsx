import type { Metadata } from "next";
import { ChangePasswordForm } from "@/components/Account";

export const metadata: Metadata = { title: "Cambiar contraseña · KitListo", robots: { index: false, follow: false } };

export default function ChangePasswordPage() {
  return <ChangePasswordForm />;
}
