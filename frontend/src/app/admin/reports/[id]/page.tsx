import { ReportDetailPanel } from "@/components/Moderation";

export default async function AdminReportPage({ params }: { params: Promise<{ id: string }> }) {
  const { id } = await params;
  return <ReportDetailPanel id={id} />;
}
