import { apiRequest } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import type { ItemCategory } from "@/lib/school-lists";

/** Pedidos (Fase 5a/5b): comprador invitado con enlace privado, seña u online simulados y gestión de la librería. */

export type OrderStatus =
  | "AWAITING_DEPOSIT"
  | "AWAITING_ONLINE_PAYMENT"
  | "REQUESTED"
  | "CONFIRMED"
  | "PREPARING"
  | "READY_FOR_PICKUP"
  | "COMPLETED"
  | "CANCELLED"
  | "EXPIRED"
  | "REJECTED";

export const ORDER_STATUS_LABELS: Record<OrderStatus, string> = {
  AWAITING_DEPOSIT: "Esperando el pago de la seña",
  AWAITING_ONLINE_PAYMENT: "Esperando el pago online",
  REQUESTED: "Pendiente de confirmación",
  CONFIRMED: "Confirmado",
  PREPARING: "En preparación",
  READY_FOR_PICKUP: "Listo para retirar",
  COMPLETED: "Entregado",
  CANCELLED: "Cancelado",
  EXPIRED: "Vencido",
  REJECTED: "Rechazado por la librería",
};

export const MAX_ORDER_QUANTITY = 3;

export type PaymentMethod = "PAY_AT_STORE" | "DEPOSIT" | "ONLINE";
export type PaymentStatus = "PENDING" | "APPROVED" | "REJECTED" | "EXPIRED" | "REFUNDED_SIMULATED";

export const PAYMENT_STATUS_LABELS: Record<PaymentStatus, string> = {
  PENDING: "Pendiente",
  APPROVED: "Aprobado",
  REJECTED: "Rechazado",
  EXPIRED: "Vencido",
  REFUNDED_SIMULATED: "Reembolsado (simulado)",
};

export interface OrderPaymentAttempt {
  id: string;
  kind: "DEPOSIT" | "ONLINE";
  amount: string;
  status: PaymentStatus;
  createdAt: string;
  updatedAt: string;
}

/** Montos calculados por el servidor: lo que se paga al pedir, el saldo en el local y lo pagado vigente. */
export interface OrderPayment {
  payNow: string;
  payAtStore: string;
  paid: string;
  attempts: OrderPaymentAttempt[];
}

export function isAwaitingPayment(status: OrderStatus): boolean {
  return status === "AWAITING_DEPOSIT" || status === "AWAITING_ONLINE_PAYMENT";
}

interface PaymentOptionsOffer {
  price: string;
  deposit: { type: "FIXED" | "PERCENT"; value: string } | null;
  payAtStore: boolean;
  payOnline: boolean;
}

/** Formas de cobro que acepta la oferta, en orden de preferencia. */
export function paymentOptions(offer: PaymentOptionsOffer): PaymentMethod[] {
  const options: PaymentMethod[] = [];
  if (offer.payAtStore) options.push("PAY_AT_STORE");
  if (offer.deposit) options.push("DEPOSIT");
  if (offer.payOnline) options.push("ONLINE");
  return options;
}

/**
 * Estimación para mostrar antes de pedir (el servidor calcula el monto real con la misma regla): seña porcentual sobre
 * el total, seña fija por kit con el total como tope, online = total.
 */
export function estimatePayNow(offer: PaymentOptionsOffer, method: PaymentMethod, quantity: number): number {
  const total = Number(offer.price) * quantity;
  if (method === "ONLINE") return total;
  if (method === "DEPOSIT" && offer.deposit) {
    const value = Number(offer.deposit.value);
    return offer.deposit.type === "PERCENT" ? Math.round(total * value) / 100 : Math.min(value * quantity, total);
  }
  return 0;
}

export const PAYMENT_METHOD_LABELS: Record<PaymentMethod, string> = {
  PAY_AT_STORE: "Pago en el local al retirar",
  DEPOSIT: "Seña ahora y el resto en el local",
  ONLINE: "Pago online del total",
};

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
  paymentMethod: PaymentMethod;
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
  payment: OrderPayment;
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
  paymentMethod: PaymentMethod;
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
  paymentMethod: PaymentMethod;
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
  payment: OrderPayment;
  whatsappUrl: string | null;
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

/** Pago simulado (solo local/test/demo, sin dinero real): el comprador elige el resultado. */
export function payOrder(
  token: string,
  outcome: "APPROVED" | "REJECTED" | "PENDING",
  idempotencyKey: string,
): Promise<PublicOrder> {
  return apiRequest<PublicOrder>(
    "POST",
    "/orders/current/payments",
    { outcome },
    { [TOKEN_HEADER]: token, "Idempotency-Key": idempotencyKey },
  );
}

export function resolvePayment(
  token: string,
  paymentId: string,
  outcome: "APPROVED" | "REJECTED",
): Promise<PublicOrder> {
  return apiRequest<PublicOrder>(
    "POST",
    `/orders/current/payments/${encodeURIComponent(paymentId)}/resolve`,
    { outcome },
    { [TOKEN_HEADER]: token },
  );
}

/** Pide reenviar el enlace privado al email del pedido. La respuesta es siempre la misma (no revela si existe). */
export function resendOrderLink(code: string, email: string): Promise<void> {
  return apiRequest<void>("POST", "/orders/link-resend", { code: code.trim(), email: email.trim() });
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
