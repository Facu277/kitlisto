import type { Metadata } from "next";
import { ResendInquiryLinksForm } from "@/components/Inquiries";

// Destino de los avisos por email: el aviso nunca lleva el enlace privado ni el texto de los mensajes.
export const metadata: Metadata = { title: "Tu consulta · KitListo", robots: { index: false, follow: false } };

export default function BuyerInquiriesPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Tu consulta</h1>
      <p>
        Para ver la respuesta de la librería, abrí el enlace privado que recibiste al consultar. Si lo perdiste, podés
        pedir uno nuevo.
      </p>
      <ResendInquiryLinksForm />
    </div>
  );
}
