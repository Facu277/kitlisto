import type { EducationLevel } from "./academics";
import { apiRequest } from "./api";
import { formatPrice, type PageResult } from "./catalog";
import type { ItemCategory } from "./school-lists";

/** Contratos de marketplace.web (portal público). Importes como texto ("1234.50"). */
export interface InstitutionResult {
  slug: string;
  name: string;
  listCount: number;
}

export interface PublicList {
  versionId: string;
  institutionName: string;
  institutionSlug: string;
  year: number;
  level: EducationLevel;
  gradeName: string;
  division: string | null;
  versionNumber: number;
  publishedAt: string;
  itemCount: number;
  offerCount: number;
}

export interface PublicListItem {
  position: number;
  category: ItemCategory;
  description: string;
  quantity: number;
  mandatory: boolean;
  notes: string | null;
}

export interface Seller {
  name: string;
  slug: string;
}

export interface OfferCard {
  id: string;
  title: string;
  seller: Seller;
  price: string;
  currency: string;
  deposit: { type: "FIXED" | "PERCENT"; value: string } | null;
  payAtStore: boolean;
  payOnline: boolean;
  available: boolean;
  validUntil: string;
  mandatoryCovered: number;
  mandatoryTotal: number;
  optionalCovered: number;
  optionalTotal: number;
  pickupCities: string[];
}

export interface OfferSearch {
  list: PublicList;
  offers: OfferCard[];
  facets: { sellers: Seller[]; cities: string[] };
}

export interface PickupStore {
  id: string;
  name: string;
  addressLine: string;
  city: string;
  province: string;
  pickupNotes: string | null;
}

export interface PublicOfferItem {
  position: number;
  category: ItemCategory;
  description: string;
  requestedQuantity: number;
  mandatory: boolean;
  notes: string | null;
  /** null si el artículo no está en el kit. */
  product: {
    name: string;
    brand: string | null;
    quantity: number;
    substitutes: { name: string; brand: string | null }[];
  } | null;
}

export interface PublicOfferDetail {
  offer: OfferCard;
  description: string | null;
  validFrom: string | null;
  publishedAt: string;
  list: PublicList;
  stores: PickupStore[];
  items: PublicOfferItem[];
}

export type PaymentFilter = "STORE" | "DEPOSIT" | "ONLINE";

export const PAYMENT_LABELS: Record<PaymentFilter, string> = {
  STORE: "Pago en el local",
  DEPOSIT: "Con seña",
  ONLINE: "Pago online",
};

export interface OfferFilters {
  payment?: PaymentFilter;
  seller?: string;
  city?: string;
  inStock?: boolean;
}

/** Máximo de ofertas a comparar a la vez. */
export const MAX_COMPARE = 3;

const BASE = "/marketplace";

export function searchInstitutions(q: string, page: number): Promise<PageResult<InstitutionResult>> {
  const params = new URLSearchParams({ page: String(Math.max(0, page)), size: "20" });
  if (q.trim()) params.set("q", q.trim());
  return apiRequest<PageResult<InstitutionResult>>("GET", `${BASE}/institutions?${params.toString()}`);
}

export function institutionLists(slug: string): Promise<PublicList[]> {
  return apiRequest<PublicList[]>("GET", `${BASE}/school-lists?institution=${encodeURIComponent(slug)}`);
}

export function listOffers(versionId: string, filters: OfferFilters): Promise<OfferSearch> {
  const params = new URLSearchParams({ listVersionId: versionId });
  if (filters.payment) params.set("payment", filters.payment);
  if (filters.seller) params.set("seller", filters.seller);
  if (filters.city) params.set("city", filters.city);
  if (filters.inStock) params.set("inStock", "true");
  return apiRequest<OfferSearch>("GET", `${BASE}/offers?${params.toString()}`);
}

export function publicOffer(id: string): Promise<PublicOfferDetail> {
  return apiRequest<PublicOfferDetail>("GET", `${BASE}/offers/${encodeURIComponent(id)}`);
}

/** Texto de cobro: "Pago en el local · Seña 20% · Pago online (simulado)". */
export function paymentSummary(offer: OfferCard): string {
  const parts: string[] = [];
  if (offer.payAtStore) parts.push("Pago en el local");
  if (offer.deposit) {
    parts.push(
      offer.deposit.type === "PERCENT"
        ? `Seña ${Number(offer.deposit.value)}%`
        : `Seña ${formatPrice(offer.deposit.value, offer.currency)} por kit`,
    );
  }
  if (offer.payOnline) parts.push("Pago online");
  return parts.join(" · ");
}

/** Ids válidos para comparar a partir de ?ids=a,b,c (únicos, como máximo 3). */
export function parseCompareIds(raw: string | null | undefined): string[] {
  if (!raw) return [];
  const ids = raw
    .split(",")
    .map((s) => s.trim())
    .filter((s) => /^[0-9a-f-]{36}$/i.test(s));
  return [...new Set(ids)].slice(0, MAX_COMPARE);
}
