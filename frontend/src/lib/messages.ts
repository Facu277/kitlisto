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
