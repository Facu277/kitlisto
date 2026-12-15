import type { Metadata } from "next";
import { ActivateAccount } from "@/components/Account";

// El enlace es privado: no se indexa ni se envía como referer (Referrer-Policy: no-referrer).
export const metadata: Metadata = { title: "Activá tu cuenta · KitListo", robots: { index: false, follow: false } };

export default async function ActivatePage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  return <ActivateAccount token={token} />;
}
