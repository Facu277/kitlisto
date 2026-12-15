import type { Metadata } from "next";
import Link from "next/link";
import { BrandLink } from "@/components/Brand";
import { ListToKit } from "@/components/ListToKit";
import { LoginForm } from "@/components/LoginForm";

export const metadata: Metadata = { title: "Ingresar · KitListo" };

export default function LoginPage() {
  return (
    <main className="grid min-h-screen lg:grid-cols-[1fr_minmax(26rem,32rem)]">
      {/* Panel de bienvenida: solo desde pantallas anchas; en celular el formulario va primero. */}
      <section
        aria-labelledby="login-intro"
        className="papel-cuadriculado hidden flex-col justify-center gap-8 border-r border-slate-200 px-12 py-10 lg:flex"
      >
        <h2 id="login-intro" className="max-w-[20ch] font-display text-4xl leading-[1.1]">
          De la lista del grado al kit listo para retirar
        </h2>
        <ListToKit className="max-w-xl" />
        <ol className="grid max-w-xl grid-cols-3 gap-4 text-sm text-slate-700">
          <li>
            <strong className="block font-display text-base text-grafito">1. La escuela publica</strong>
            la lista oficial de cada grado.
          </li>
          <li>
            <strong className="block font-display text-base text-grafito">2. La librería arma</strong>
            el kit y le pone precio.
          </li>
          <li>
            <strong className="block font-display text-base text-grafito">3. El comprador reserva</strong>y lo retira en
            el local.
          </li>
        </ol>
      </section>
      <div className="flex flex-col justify-center bg-white px-5 py-10 sm:px-10">
        <div className="mx-auto w-full max-w-sm">
          <div className="mb-8">
            <BrandLink href="/kits" />
          </div>
          <h1 className="mb-1 text-3xl">Ingresar</h1>
          <p className="mb-6 text-slate-600">Para librerías, instituciones y la administración de la plataforma.</p>
          <LoginForm />
          <p className="mt-6 text-sm text-slate-600">
            ¿Buscás el kit de una lista escolar?{" "}
            <Link href="/kits" className="font-medium text-sky-800 underline underline-offset-4">
              Ver ofertas sin cuenta
            </Link>
          </p>
        </div>
      </div>
    </main>
  );
}
