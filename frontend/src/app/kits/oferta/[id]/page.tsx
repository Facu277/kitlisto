import type { Metadata } from "next";
import { PublicOffer } from "@/components/Marketplace";

export const metadata: Metadata = { title: "Oferta · KitListo" };

export default async function OfferPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <PublicOffer offerId={id} />;
}
