import { apiRequest } from "./api";
import type { ItemCategory } from "./school-lists";

/** Contrato de catalog.web.ProductResponse. `price` es texto decimal con 2 decimales ("1234.50"). */
export interface Product {
  id: string;
  sku: string;
  name: string;
  description: string | null;
  category: ItemCategory;
  brand: string | null;
  price: string;
  currency: string;
  status: "ACTIVE" | "ARCHIVED";
  createdAt: string;
  updatedAt: string;
}

/** Contrato de shared.PageResult (página base 0). */
export interface PageResult<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export const PAGE_SIZE = 20;

export interface ProductFilters {
  /** Busca en nombre o SKU (el backend trata % y _ como texto). */
  q?: string;
  category?: ItemCategory;
  status?: "ACTIVE" | "ARCHIVED";
}

const PRODUCTS = "/bookstore/catalog/products";

export function listProducts(page: number, filters: ProductFilters = {}): Promise<PageResult<Product>> {
  const safePage = Number.isInteger(page) && page >= 0 ? page : 0;
  const params = new URLSearchParams({ page: String(safePage), size: String(PAGE_SIZE) });
  const q = filters.q?.trim();
  if (q) params.set("q", q);
  if (filters.category) params.set("category", filters.category);
  if (filters.status && filters.status !== "ACTIVE") params.set("status", filters.status);
  return apiRequest<PageResult<Product>>("GET", `${PRODUCTS}?${params.toString()}`);
}

/** Cuerpo de alta. `price` va como texto decimal normalizado ("1234.50"): sin coma flotante. */
export interface ProductInput {
  sku: string;
  name: string;
  description: string | null;
  category: ItemCategory;
  brand: string | null;
  price: string;
}

export function createProduct(input: ProductInput): Promise<Product> {
  return apiRequest<Product>("POST", PRODUCTS, input);
}

/** Cambio parcial: lo ausente no cambia; descripción o marca vacías ("") se borran. El SKU no se modifica. */
export function updateProduct(id: string, changes: Partial<Omit<ProductInput, "sku">>): Promise<Product> {
  return apiRequest<Product>("PATCH", `${PRODUCTS}/${encodeURIComponent(id)}`, changes);
}

export function archiveProduct(id: string): Promise<void> {
  return apiRequest<void>("DELETE", `${PRODUCTS}/${encodeURIComponent(id)}`);
}

export const PRODUCT_LIMITS = { skuMax: 64, nameMax: 200, descriptionMax: 2000, brandMax: 80 } as const;
export const SKU_PATTERN = /^[A-Za-z0-9][A-Za-z0-9._-]*$/;

/**
 * Convierte lo que escribe el usuario en un decimal con 2 decimales, o null si no es válido.
 * Acepta coma o punto decimal ("1234,5" → "1234.50"); no acepta separadores de miles ni negativos.
 */
export function parsePriceInput(raw: string): string | null {
  const text = raw.trim().replace(/^\$\s*/, "");
  if (text.includes(",") && text.includes(".")) return null;
  const normalized = text.replace(",", ".");
  const match = /^(\d{1,12})(?:\.(\d{1,2}))?$/.exec(normalized);
  if (!match) return null;
  const [, integer = "0", decimals = ""] = match;
  return `${String(Number(integer))}.${decimals.padEnd(2, "0")}`;
}

/** "1234.50" → "1234,50" para precargar un formulario. */
export function priceToInput(price: string): string {
  return price.replace(".", ",");
}

/**
 * Formatea un precio decimal en texto ("1234.50" → "$ 1.234,50") sin pasar por coma flotante.
 * Si el valor no tiene el formato esperado se muestra tal cual, junto a la moneda.
 */
export function formatPrice(price: string, currency: string): string {
  const match = /^(-?)(\d+)\.(\d{2})$/.exec(price);
  if (!match) {
    return `${price} ${currency}`;
  }
  const [, sign, integer = "", decimals = ""] = match;
  const grouped = integer.replace(/\B(?=(\d{3})+(?!\d))/g, ".");
  const symbol = currency === "ARS" ? "$" : currency;
  return `${sign}${symbol} ${grouped},${decimals}`;
}
