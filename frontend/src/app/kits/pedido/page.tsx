import type { Metadata } from "next";
import { ResendLinkForm } from "@/components/Orders";

// Destino de los avisos por email: el aviso nunca lleva el enlace privado ni datos del pedido.
export const metadata: Metadata = { title: "Tu pedido · KitListo", robots: { index: false, follow: false } };

export default function BuyerOrdersPage() {
  return (
    <div className="space-y-4">
      <h1 className="text-2xl font-semibold">Tu pedido</h1>
      <p>
        Para ver tu pedido, sus mensajes o cancelarlo, abrí el enlace privado que recibiste al pedir. Si lo perdiste,
        podés pedir uno nuevo.
      </p>
      <ResendLinkForm />
    </div>
  );
}
