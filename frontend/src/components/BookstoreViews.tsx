"use client";

import { ProductList } from "./ProductList";
import { useSession } from "./SessionGate";
import { StoreManager } from "./StoreManager";

/** Solo el OWNER ve acciones de edición; el backend rechaza igual cualquier escritura del STAFF. */
function useCanEdit(): boolean {
  return useSession().role === "BOOKSTORE_OWNER";
}

export function CatalogView() {
  return <ProductList canEdit={useCanEdit()} />;
}

export function StoresView() {
  return <StoreManager canEdit={useCanEdit()} />;
}
