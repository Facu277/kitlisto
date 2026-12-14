import type { Metadata } from "next";
import Link from "next/link";
import { LoginForm } from "@/components/LoginForm";

export const metadata: Metadata = { title: "Ingresar · KitListo" };

export default function LoginPage() {
  return (
    <main className="flex min-h-screen items-center justify-center px-4">
      <div className="w-full max-w-sm rounded-lg border border-slate-200 bg-white p-6 shadow-sm">
        <h1 className="mb-1 text-xl font-semibold">Ingresar a KitListo</h1>
        <p className="mb-6 text-sm text-slate-600">Acceso para el personal de librerías.</p>
        <LoginForm />
        <p className="mt-6 text-sm text-slate-600">
          ¿Buscás el kit de una lista escolar?{" "}
          <Link href="/kits" className="text-sky-800 underline">
            Ver ofertas
          </Link>
        </p>
      </div>
    </main>
  );
}
