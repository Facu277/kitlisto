import { apiRequest } from "./api";

/** Contrato de catalog.web.ProductResponse. `price` es texto decimal con 2 decimales ("1234.50"). */
export interface Product {
  id: string;
  sku: string;
  name: string;
  description: string | null;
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

export function listProducts(page: number): Promise<PageResult<Product>> {
  const safePage = Number.isInteger(page) && page >= 0 ? page : 0;
  return apiRequest<PageResult<Product>>("GET", `/bookstore/catalog/products?page=${safePage}&size=${PAGE_SIZE}`);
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
