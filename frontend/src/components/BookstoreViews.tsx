"use client";

import { CatalogImport } from "./CatalogImport";
import { MappingPanel } from "./MappingPanel";
import { OfferEditor } from "./OfferEditor";
import { CreateOfferForm, OfferList } from "./Offers";
import { BookstoreOrderList, BookstoreOrderPanel } from "./Orders";
import { ProductList } from "./ProductList";
import { PublishedListView } from "./PublishedLists";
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

/** Lista publicada con las equivalencias de la librería debajo. */
export function PublishedListWithMappingsView({ versionId }: { versionId: string }) {
  const canEdit = useCanEdit();
  return (
    <div className="space-y-8">
      <PublishedListView versionId={versionId} />
      <MappingPanel versionId={versionId} canEdit={canEdit} />
      {canEdit && <CreateOfferForm versionId={versionId} defaultTitle="Kit completo" />}
    </div>
  );
}

export function OffersView() {
  return <OfferList />;
}

export function OfferEditorView({ offerId }: { offerId: string }) {
  return <OfferEditor offerId={offerId} canEdit={useCanEdit()} />;
}

export function OrdersView() {
  return <BookstoreOrderList />;
}

export function OrderDetailView({ orderId }: { orderId: string }) {
  return <BookstoreOrderPanel orderId={orderId} isOwner={useCanEdit()} />;
}
