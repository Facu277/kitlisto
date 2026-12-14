import type { Metadata } from "next";
import { InstitutionLists } from "@/components/Marketplace";

export const metadata: Metadata = { title: "Listas escolares · KitListo" };

export default async function InstitutionPage({ params }: { params: Promise<{ slug: string }> }) {
  const { slug } = await params;
  return <InstitutionLists slug={slug} />;
}
