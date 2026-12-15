import { TenantDetailPanel } from "@/components/Admin";

export default async function AdminTenantPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <TenantDetailPanel id={id} />;
}
