import { AuditViewer } from "@/components/Admin";

export default async function AdminAuditPage({ searchParams }: { searchParams: Promise<{ account?: string }> }) {
  const { account } = await searchParams;
  const valid = account && /^[0-9a-f-]{36}$/i.test(account) ? account : "";
  return <AuditViewer key={valid} initialAccount={valid} />;
}
