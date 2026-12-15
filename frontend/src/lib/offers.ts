import { apiRequest } from "./api";
import type { PageResult } from "./catalog";
import type { ItemCategory, PublishedListSummary } from "./school-lists";

export type OfferStatus = "DRAFT" | "PUBLISHED" | "PAUSED" | "OUT_OF_STOCK" | "EXPIRED" | "ARCHIVED";

export const OFFER_STATUS_LABELS: Record<OfferStatus, string> = {
  DRAFT: "Borrador",
  PUBLISHED: "Publicada",
  PAUSED: "Pausada",
  OUT_OF_STOCK: "Sin stock",
  EXPIRED: "Vencida",
  ARCHIVED: "Archivada",
};

export type PausedReason = "MANUAL" | "LIST_CHANGED" | "LIST_UNAVAILABLE";

export const PAUSED_REASON_LABELS: Record<PausedReason, string> = {
  MANUAL: "La pausaste vos.",
  LIST_CHANGED: "La institución publicó una versión nueva de la lista: creá una oferta sobre la versión vigente.",
  LIST_UNAVAILABLE: "La lista escolar dejó de estar disponible.",
};

/** Publicada, sin stock o vencida: kit congelado; solo cambian el stock y la fecha de fin. */
export function isLive(status: OfferStatus): boolean {
  return status === "PUBLISHED" || status === "OUT_OF_STOCK" || status === "EXPIRED";
}

/** Borrador o pausada: se editan el kit y los datos. */
export function isEditable(status: OfferStatus): boolean {
  return status === "DRAFT" || status === "PAUSED";
}

export type DepositType = "FIXED" | "PERCENT";

/** Contrato de offers.web.OfferResponses. Importes como texto decimal ("1234.50"); fechas "AAAA-MM-DD". */
export interface Offer {
  id: string;
  listVersionId: string;
  title: string;
  description: string | null;
  status: OfferStatus;
  price: string | null;
  currency: string;
  availableKits: number;
  validFrom: string | null;
  validUntil: string | null;
  payAtStore: boolean;
  deposit: { type: DepositType; value: string } | null;
  payOnline: boolean;
  revision: number;
  createdAt: string;
  updatedAt: string;
  pausedReason: PausedReason | null;
  publishedAt: string | null;
}

export interface ProductOption {
  id: string;
  sku: string;
  name: string;
  category: ItemCategory;
  brand: string | null;
  price: string;
  currency: string;
  status: "ACTIVE" | "ARCHIVED";
}

/** Artículo de la lista visto desde la oferta; `product`/`quantity` null si no está en el kit. */
export interface OfferItem {
  position: number;
  category: ItemCategory | null;
  description: string | null;
  requestedQuantity: number | null;
  mandatory: boolean | null;
  notes: string | null;
  options: ProductOption[];
  product: ProductOption | null;
  quantity: number | null;
}

export type MissingCode =
  | "LIST_UNAVAILABLE"
  | "LIST_NOT_CURRENT"
  | "NO_ITEMS"
  | "MANDATORY_ITEMS_MISSING"
  | "PRODUCT_UNAVAILABLE"
  | "PRICE_MISSING"
  | "DEPOSIT_TOO_HIGH"
  | "STORE_MISSING"
  | "PAYMENT_MISSING"
  | "VALIDITY_MISSING"
  | "VALIDITY_EXPIRED"
  | "ONLINE_NOT_IN_PLAN";

export const MISSING_LABELS: Record<MissingCode, string> = {
  LIST_UNAVAILABLE: "La lista escolar ya no está disponible.",
  LIST_NOT_CURRENT: "La institución publicó una versión más nueva de la lista.",
  NO_ITEMS: "El kit no tiene productos.",
  MANDATORY_ITEMS_MISSING: "Hay artículos obligatorios fuera del kit.",
  PRODUCT_UNAVAILABLE: "Algún producto del kit está archivado o ya no es una equivalencia del artículo.",
  PRICE_MISSING: "Falta el precio final del kit.",
  DEPOSIT_TOO_HIGH: "La seña fija debe ser menor que el precio.",
  STORE_MISSING: "Falta elegir al menos una sucursal de retiro activa.",
  PAYMENT_MISSING: "Falta elegir al menos una forma de cobro.",
  VALIDITY_MISSING: "Falta la fecha de fin de la vigencia.",
  VALIDITY_EXPIRED: "La vigencia ya terminó.",
  ONLINE_NOT_IN_PLAN: "El pago online es del plan Pro: desactivalo para publicar con el plan Básico.",
};

export interface Readiness {
  ready: boolean;
  missing: MissingCode[];
  mandatoryMissing: number;
}

export interface OfferDetail {
  offer: Offer;
  /** null si la lista ya no es visible para la librería. */
  list: PublishedListSummary | null;
  listCurrent: boolean;
  storeIds: string[];
  items: OfferItem[];
  suggestedPrice: string;
  readiness: Readiness;
  /** Los productos del kit son la copia congelada al publicar. */
  frozen: boolean;
}

export interface OfferSummary {
  offer: Offer;
  list: PublishedListSummary | null;
  lineCount: number;
}

export interface OfferSettingsInput {
  title: string;
  description: string | null;
  price: string | null;
  validFrom: string | null;
  validUntil: string | null;
  storeIds: string[];
  payAtStore: boolean;
  deposit: { type: DepositType; value: string } | null;
  payOnline: boolean;
}

export interface OfferLineInput {
  position: number;
  productId: string;
  quantity: number;
}

export const OFFER_LIMITS = {
  titleMax: 120,
  descriptionMax: 1000,
  quantityMin: 1,
  quantityMax: 999,
  stockMax: 100_000,
} as const;
export const PAGE_SIZE = 20;

const OFFERS = "/bookstore/offers";
const one = (id: string) => `${OFFERS}/${encodeURIComponent(id)}`;

export function listOffers(page: number, status?: OfferStatus): Promise<PageResult<OfferSummary>> {
  const params = new URLSearchParams({ page: String(page >= 0 ? page : 0), size: String(PAGE_SIZE) });
  if (status) params.set("status", status);
  return apiRequest<PageResult<OfferSummary>>("GET", `${OFFERS}?${params.toString()}`);
}

export function getOffer(id: string): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("GET", one(id));
}

export function createOffer(listVersionId: string, title: string, fromMappings: boolean): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("POST", OFFERS, { listVersionId, title, fromMappings });
}

export function updateOfferSettings(id: string, revision: number, input: OfferSettingsInput): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("PUT", one(id), { revision, ...input });
}

export function replaceOfferItems(id: string, revision: number, items: OfferLineInput[]): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("PUT", `${one(id)}/items`, { revision, items });
}

export function publishOffer(id: string, revision: number): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("POST", `${one(id)}/publish`, { revision });
}

export function pauseOffer(id: string): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("POST", `${one(id)}/pause`);
}

/** Definitivo: una oferta archivada no se reactiva. */
export function archiveOffer(id: string): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("POST", `${one(id)}/archive`);
}

/** Stock absoluto; `expected` es el valor que se vio (409 STOCK_CHANGED si cambió). */
export function adjustOfferStock(id: string, expected: number, availableKits: number): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("PATCH", `${one(id)}/stock`, { expectedAvailableKits: expected, availableKits });
}

export function updateOfferValidity(id: string, validUntil: string): Promise<OfferDetail> {
  return apiRequest<OfferDetail>("PATCH", `${one(id)}/validity`, { validUntil });
}
