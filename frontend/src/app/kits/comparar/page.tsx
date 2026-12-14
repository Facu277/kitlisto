import type { Metadata } from "next";
import { OfferCompare } from "@/components/Marketplace";
import { parseCompareIds } from "@/lib/marketplace";

export const metadata: Metadata = { title: "Comparar ofertas · KitListo" };

export default async function ComparePage({ searchParams }: { searchParams: Promise<{ ids?: string | string[] }> }) {
  const { ids } = await searchParams;
  return <OfferCompare ids={parseCompareIds(Array.isArray(ids) ? ids.join(",") : ids)} />;
}
