import { apiRequest } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import type { MessageAuthor, ReportReason } from "@/lib/messages";

/**
 * Moderación de denuncias (Fase 6b). El admin ve metadatos; el texto de los mensajes solo mientras la denuncia está
 * abierta y con una acción explícita que queda auditada (el backend y la base lo imponen).
 */

export type ReportStatus = "OPEN" | "DISMISSED" | "ACTION_TAKEN";
export type ReportOutcome = "DISMISSED" | "ACTION_TAKEN";

export const REPORT_STATUS_LABELS: Record<ReportStatus, string> = {
  OPEN: "Abierta",
  DISMISSED: "Desestimada",
  ACTION_TAKEN: "Se tomaron medidas",
};
export const CONVERSATION_KIND_LABELS: Record<string, string> = { ORDER: "Pedido", INQUIRY: "Consulta" };
export const REPORTER_LABELS: Record<MessageAuthor, string> = { BUYER: "Comprador", BOOKSTORE: "Librería" };

export interface ReportRow {
  id: string;
  accountId: string;
  accountName: string | null;
  conversationId: string;
  kind: string;
  offerTitle: string | null;
  reporter: MessageAuthor;
  reason: ReportReason;
  status: ReportStatus;
  createdAt: string;
  resolvedAt: string | null;
  resolutionNote: string | null;
  conversationCreatedAt: string;
  moderationClosedAt: string | null;
  messagesDeleted: boolean;
  openReportsOnConversation: number;
}

export interface ReviewMessage {
  id: string;
  author: MessageAuthor;
  body: string;
  createdAt: string;
}

export interface ReportMessages {
  report: ReportRow;
  messages: ReviewMessage[];
}

export function listReports(status: ReportStatus | "", page: number): Promise<PageResult<ReportRow>> {
  const search = new URLSearchParams();
  if (status) search.set("status", status);
  search.set("page", String(page));
  search.set("size", "20");
  return apiRequest<PageResult<ReportRow>>("GET", `/admin/reports?${search.toString()}`);
}

export function getReport(id: string): Promise<ReportRow> {
  return apiRequest<ReportRow>("GET", `/admin/reports/${encodeURIComponent(id)}`);
}

/** Lectura auditada del texto (POST a propósito: es una acción, no una consulta que se pueda precargar). */
export function readReportMessages(id: string): Promise<ReportMessages> {
  return apiRequest<ReportMessages>("POST", `/admin/reports/${encodeURIComponent(id)}/messages`);
}

export function resolveReport(
  id: string,
  outcome: ReportOutcome,
  note: string,
  closeConversation: boolean,
): Promise<ReportRow> {
  return apiRequest<ReportRow>("POST", `/admin/reports/${encodeURIComponent(id)}/resolve`, {
    outcome,
    note: note.trim() || null,
    closeConversation,
  });
}
