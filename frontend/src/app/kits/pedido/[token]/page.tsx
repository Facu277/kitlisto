import type { Metadata } from "next";
import { BuyerOrder } from "@/components/Orders";

// El enlace es privado: no se indexa ni se envía como referer (Referrer-Policy: no-referrer).
export const metadata: Metadata = { title: "Tu pedido · KitListo", robots: { index: false, follow: false } };

export default async function BuyerOrderPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  return <BuyerOrder token={token} />;
}
