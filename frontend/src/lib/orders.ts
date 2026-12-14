import { apiRequest } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import type { ItemCategory } from "@/lib/school-lists";

/** Pedidos (Fase 5a): comprador invitado con enlace privado y gestión de la librería. */

export type OrderStatus =
  "REQUESTED" | "CONFIRMED" | "PREPARING" | "READY_FOR_PICKUP" | "COMPLETED" | "CANCELLED" | "EXPIRED" | "REJECTED";

export const ORDER_STATUS_LABELS: Record<OrderStatus, string> = {
  REQUESTED: "Pendiente de confirmación",
  CONFIRMED: "Confirmado",
  PREPARING: "En preparación",
  READY_FOR_PICKUP: "Listo para retirar",
  COMPLETED: "Entregado",
  CANCELLED: "Cancelado",
  EXPIRED: "Vencido (sin respuesta de la librería)",
  REJECTED: "Rechazado por la librería",
};

export const MAX_ORDER_QUANTITY = 3;

export interface OrderItem {
  position: number;
  category: ItemCategory;
  description: string;
  mandatory: boolean;
  requestedQuantity: number;
  productName: string | null;
  productBrand: string | null;
  productQuantity: number | null;
}

export interface OrderPickup {
  name: string;
  address: string;
  notes: string | null;
}

export interface OrderBuyer {
  name: string | null;
  email: string | null;
  phone: string | null;
}

export interface PublicOrder {
  code: string;
  status: OrderStatus;
  quantity: number;
  paymentMethod: string;
  offerTitle: string;
  sellerName: string;
  unitPrice: string;
  total: string;
  currency: string;
  listLabel: string;
  pickup: OrderPickup;
  buyer: OrderBuyer;
  createdAt: string;
  expiresAt: string | null;
  cancellable: boolean;
  rejectReason: string | null;
  items: OrderItem[];
}

export interface CreatedOrder {
  accessToken: string;
  replayed: boolean;
  order: PublicOrder;
}

export interface NewOrderInput {
  offerId: string;
  storeId: string;
  quantity: number;
  buyerName: string;
  buyerEmail: string | null;
  buyerPhone: string | null;
  acceptTerms: boolean;
}

export interface BookstoreOrderSummary {
  id: string;
  code: string;
  status: OrderStatus;
  quantity: number;
  total: string;
  currency: string;
  offerTitle: string;
  listLabel: string;
  buyerName: string | null;
  storeName: string;
  createdAt: string;
  expiresAt: string | null;
}

export interface BookstoreOrderDetail {
  id: string;
  code: string;
  status: OrderStatus;
  quantity: number;
  paymentMethod: string;
  offerId: string;
  offerTitle: string;
  unitPrice: string;
  total: string;
  currency: string;
  listLabel: string;
  pickup: OrderPickup;
  buyer: OrderBuyer;
  anonymized: boolean;
  rejectReason: string | null;
  createdAt: string;
  updatedAt: string;
  expiresAt: string | null;
  closedAt: string | null;
  items: OrderItem[];
}

export type OrderAction = "confirm" | "reject" | "prepare" | "ready" | "complete";

/** Acciones posibles por estado; confirmar y rechazar solo para la persona propietaria. */
export function availableActions(status: OrderStatus, isOwner: boolean): OrderAction[] {
  switch (status) {
    case "REQUESTED":
      return isOwner ? ["confirm", "reject"] : [];
    case "CONFIRMED":
      return ["prepare", "ready"];
    case "PREPARING":
      return ["ready"];
    case "READY_FOR_PICKUP":
      return ["complete"];
    default:
      return [];
  }
}

export const ACTION_LABELS: Record<OrderAction, string> = {
  confirm: "Confirmar pedido",
  reject: "Rechazar",
  prepare: "Empezar a preparar",
  ready: "Marcar listo para retirar",
  complete: "Marcar entregado",
};

const TOKEN_HEADER = "X-Order-Token";
const TOKEN_FORMAT = /^[A-Za-z0-9_-]{43}$/;

export function isOrderToken(value: string): boolean {
  return TOKEN_FORMAT.test(value);
}

/** Ruta de la página privada del pedido (el token nunca va en la URL de la API). */
export function orderLinkPath(token: string): string {
  return `/kits/pedido/${token}`;
}

export function createOrder(input: NewOrderInput, idempotencyKey: string): Promise<CreatedOrder> {
  return apiRequest<CreatedOrder>("POST", "/orders", input, { "Idempotency-Key": idempotencyKey });
}

export function currentOrder(token: string): Promise<PublicOrder> {
  return apiRequest<PublicOrder>("GET", "/orders/current", undefined, { [TOKEN_HEADER]: token });
}

export function cancelOrder(token: string): Promise<PublicOrder> {
  return apiRequest<PublicOrder>("POST", "/orders/current/cancel", undefined, { [TOKEN_HEADER]: token });
}

export function bookstoreOrders(status: OrderStatus | null, page: number): Promise<PageResult<BookstoreOrderSummary>> {
  const params = new URLSearchParams({ page: String(page), size: "20" });
  if (status) params.set("status", status);
  return apiRequest<PageResult<BookstoreOrderSummary>>("GET", `/bookstore/orders?${params.toString()}`);
}

export function bookstoreOrder(id: string): Promise<BookstoreOrderDetail> {
  return apiRequest<BookstoreOrderDetail>("GET", `/bookstore/orders/${encodeURIComponent(id)}`);
}

export function orderAction(id: string, action: OrderAction, reason?: string): Promise<BookstoreOrderDetail> {
  const body = action === "reject" ? { reason: reason?.trim() ? reason.trim() : null } : undefined;
  return apiRequest<BookstoreOrderDetail>("POST", `/bookstore/orders/${encodeURIComponent(id)}/${action}`, body);
}
