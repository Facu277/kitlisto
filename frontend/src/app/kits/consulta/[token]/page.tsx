import type { Metadata } from "next";
import { BuyerInquiry } from "@/components/Inquiries";

// El enlace es privado: no se indexa ni se envía como referer (Referrer-Policy: no-referrer).
export const metadata: Metadata = { title: "Tu consulta · KitListo", robots: { index: false, follow: false } };

export default async function BuyerInquiryPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  return <BuyerInquiry token={token} />;
}
