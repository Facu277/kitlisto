import { apiRequest } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import type { ConversationReport, OrderMessage, ReportReason } from "@/lib/messages";

/** Consultas sobre ofertas sin pedido (Fase 5d). El enlace privado viaja en una cabecera, nunca en la URL de la API. */

export type InquiryStatus = "OPEN" | "CLOSED";

export const INQUIRY_STATUS_LABELS: Record<InquiryStatus, string> = { OPEN: "Abierta", CLOSED: "Cerrada" };

export interface Inquiry {
  id: string;
  offerId: string;
  offerTitle: string;
  sellerName: string;
  status: InquiryStatus;
  buyerName: string | null;
  buyerEmail: string | null;
  anonymized: boolean;
  createdAt: string;
  lastActivityAt: string;
  closedAt: string | null;
  messages: OrderMessage[];
  unread: number;
  writable: boolean;
  moderationClosed: boolean;
}

export interface CreatedInquiry {
  accessToken: string;
  replayed: boolean;
  inquiry: Inquiry;
}

export interface InquirySummary {
  id: string;
  offerTitle: string;
  status: InquiryStatus;
  buyerName: string | null;
  createdAt: string;
  lastActivityAt: string;
  unread: number;
  anonymized: boolean;
}

export interface NewInquiryInput {
  offerId: string;
  buyerName: string;
  buyerEmail: string;
  body: string;
  acceptTerms: boolean;
}

const TOKEN_HEADER = "X-Conversation-Token";

export function inquiryLinkPath(token: string): string {
  return `/kits/consulta/${encodeURIComponent(token)}`;
}

export function createInquiry(input: NewInquiryInput, idempotencyKey: string): Promise<CreatedInquiry> {
  return apiRequest<CreatedInquiry>("POST", "/conversations", input, { "Idempotency-Key": idempotencyKey });
}

export function currentInquiry(token: string): Promise<Inquiry> {
  return apiRequest<Inquiry>("GET", "/conversations/current", undefined, { [TOKEN_HEADER]: token });
}

export function buyerInquiryPost(token: string, body: string): Promise<OrderMessage> {
  return apiRequest<OrderMessage>("POST", "/conversations/current/messages", { body }, { [TOKEN_HEADER]: token });
}

export function buyerInquiryRead(token: string): Promise<void> {
  return apiRequest<void>("POST", "/conversations/current/read", undefined, { [TOKEN_HEADER]: token });
}

export function buyerInquiryClose(token: string): Promise<Inquiry> {
  return apiRequest<Inquiry>("POST", "/conversations/current/close", undefined, { [TOKEN_HEADER]: token });
}

export function buyerInquiryReport(token: string, reason: ReportReason): Promise<ConversationReport> {
  return apiRequest<ConversationReport>("POST", "/conversations/current/report", { reason }, { [TOKEN_HEADER]: token });
}

export function bookstoreInquiryReport(id: string, reason: ReportReason): Promise<ConversationReport> {
  return apiRequest<ConversationReport>("POST", `/bookstore/inquiries/${encodeURIComponent(id)}/report`, { reason });
}

export function resendInquiryLinks(email: string): Promise<void> {
  return apiRequest<void>("POST", "/conversations/link-resend", { email: email.trim() });
}

export function bookstoreInquiries(status: InquiryStatus | null, page: number): Promise<PageResult<InquirySummary>> {
  const params = new URLSearchParams({ page: String(page), size: "20" });
  if (status) params.set("status", status);
  return apiRequest<PageResult<InquirySummary>>("GET", `/bookstore/inquiries?${params.toString()}`);
}

export function bookstoreInquiriesUnread(): Promise<{ total: number }> {
  return apiRequest<{ total: number }>("GET", "/bookstore/inquiries/unread");
}

export function bookstoreInquiry(id: string): Promise<Inquiry> {
  return apiRequest<Inquiry>("GET", `/bookstore/inquiries/${encodeURIComponent(id)}`);
}

export function bookstoreInquiryPost(id: string, body: string): Promise<OrderMessage> {
  return apiRequest<OrderMessage>("POST", `/bookstore/inquiries/${encodeURIComponent(id)}/messages`, { body });
}

export function bookstoreInquiryRead(id: string): Promise<void> {
  return apiRequest<void>("POST", `/bookstore/inquiries/${encodeURIComponent(id)}/read`);
}

export function bookstoreInquiryClose(id: string): Promise<Inquiry> {
  return apiRequest<Inquiry>("POST", `/bookstore/inquiries/${encodeURIComponent(id)}/close`);
}
