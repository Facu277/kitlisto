import { apiRequest } from "./api";
import type { ItemCategory, PublishedListSummary } from "./school-lists";

/** Producto vinculado (contrato de mappings.web.MappingResponses.MappedProduct). `price`: texto decimal "1234.50". */
export interface MappedProduct {
  id: string;
  sku: string;
  name: string;
  category: ItemCategory;
  brand: string | null;
  price: string;
  currency: string;
  status: "ACTIVE" | "ARCHIVED";
}

export interface ItemMapping {
  position: number;
  category: ItemCategory;
  description: string;
  quantity: number;
  mandatory: boolean;
  notes: string | null;
  primary: MappedProduct | null;
  substitutes: MappedProduct[];
}

export interface Coverage {
  totalItems: number;
  mappedItems: number;
  /** Artículos obligatorios sin producto principal. */
  mandatoryUnmapped: number;
}

export interface VersionMapping {
  list: PublishedListSummary;
  /** false si la versión fue reemplazada: sus equivalencias son de solo lectura. */
  current: boolean;
  coverage: Coverage;
  items: ItemMapping[];
}

/** Límite del backend (MappingModels.MAX_SUBSTITUTES). */
export const MAX_SUBSTITUTES = 5;

const base = (versionId: string) => `/bookstore/mappings/${encodeURIComponent(versionId)}`;

export function getMappings(versionId: string): Promise<VersionMapping> {
  return apiRequest<VersionMapping>("GET", base(versionId));
}

/** Reemplaza las equivalencias del artículo; sin principal ni sustitutos, las borra. */
export function saveItemMapping(
  versionId: string,
  position: number,
  primaryProductId: string | null,
  substituteProductIds: string[],
): Promise<ItemMapping> {
  return apiRequest<ItemMapping>("PUT", `${base(versionId)}/items/${position}`, {
    primaryProductId,
    substituteProductIds,
  });
}
