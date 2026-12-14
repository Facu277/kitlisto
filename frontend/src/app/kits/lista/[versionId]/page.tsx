import type { Metadata } from "next";
import { ListOffers } from "@/components/Marketplace";

export const metadata: Metadata = { title: "Ofertas de la lista · KitListo" };

export default async function ListPage({ params }: { params: Promise<{ versionId: string }> }) {
  const { versionId } = await params;
  return <ListOffers versionId={versionId} />;
}
