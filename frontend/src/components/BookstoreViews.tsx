"use client";

import { CatalogImport } from "./CatalogImport";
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

export function CatalogImportView() {
  if (!useCanEdit()) {
    return <p className="text-slate-600">Solo la persona propietaria de la librería puede importar productos.</p>;
  }
  return <CatalogImport />;
}
