import { apiRequest } from "@/lib/api";

/** Mensajes del pedido (Fase 5c): solo texto, entre el comprador (con su enlace) y la librería. */

export type MessageAuthor = "BUYER" | "BOOKSTORE";

export const MAX_MESSAGE_LENGTH = 1000;

export interface OrderMessage {
  id: string;
  author: MessageAuthor;
  body: string;
  createdAt: string;
}

export interface MessageThread {
  orderCode: string;
  messages: OrderMessage[];
  unread: number;
  writable: boolean;
  writableUntil: string | null;
  /** La cerró la administración tras revisar una denuncia. */
  moderationClosed: boolean;
}

/** Motivos de denuncia (lista cerrada, sin texto libre). */
export type ReportReason = "ACOSO" | "SPAM" | "FRAUDE" | "DATOS_DE_TERCEROS" | "CONTENIDO_INAPROPIADO" | "OTRO";

export const REPORT_REASON_LABELS: Record<ReportReason, string> = {
  ACOSO: "Acoso o insultos",
  SPAM: "Spam o publicidad",
  FRAUDE: "Intento de fraude",
  DATOS_DE_TERCEROS: "Datos personales de terceros",
  CONTENIDO_INAPROPIADO: "Contenido inapropiado",
  OTRO: "Otro motivo",
};

export interface ConversationReport {
  id: string;
  reason: ReportReason;
  status: string;
  createdAt: string;
  /** Ya había una denuncia abierta de esta parte. */
  replayed: boolean;
}

export interface UnreadMessages {
  total: number;
  orders: { orderId: string; unread: number }[];
}

const TOKEN_HEADER = "X-Order-Token";

export function buyerThread(token: string): Promise<MessageThread> {
  return apiRequest<MessageThread>("GET", "/orders/current/messages", undefined, { [TOKEN_HEADER]: token });
}

export function buyerPostMessage(token: string, body: string): Promise<OrderMessage> {
  return apiRequest<OrderMessage>("POST", "/orders/current/messages", { body }, { [TOKEN_HEADER]: token });
}

export function buyerMarkRead(token: string): Promise<void> {
  return apiRequest<void>("POST", "/orders/current/messages/read", undefined, { [TOKEN_HEADER]: token });
}

export function buyerReport(token: string, reason: ReportReason): Promise<ConversationReport> {
  return apiRequest<ConversationReport>("POST", "/orders/current/messages/report", { reason }, { [TOKEN_HEADER]: token });
}

export function bookstoreReport(orderId: string, reason: ReportReason): Promise<ConversationReport> {
  return apiRequest<ConversationReport>("POST", `/bookstore/orders/${encodeURIComponent(orderId)}/messages/report`, {
    reason,
  });
}

export function bookstoreThread(orderId: string): Promise<MessageThread> {
  return apiRequest<MessageThread>("GET", `/bookstore/orders/${encodeURIComponent(orderId)}/messages`);
}

export function bookstorePostMessage(orderId: string, body: string): Promise<OrderMessage> {
  return apiRequest<OrderMessage>("POST", `/bookstore/orders/${encodeURIComponent(orderId)}/messages`, { body });
}

export function bookstoreMarkRead(orderId: string): Promise<void> {
  return apiRequest<void>("POST", `/bookstore/orders/${encodeURIComponent(orderId)}/messages/read`);
}

export function bookstoreUnread(): Promise<UnreadMessages> {
  return apiRequest<UnreadMessages>("GET", "/bookstore/messages/unread");
}
