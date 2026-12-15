"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState, useSyncExternalStore, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { DEMO_ACCOUNTS, DEMO_PASSWORD } from "@/lib/demo-accounts";
import { homeFor, login } from "@/lib/session";

/** Mensajes genéricos: nunca indican si el email existe (el backend responde 401 idéntico en todos los casos). */
export function loginErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    switch (error.status) {
      case 400:
      case 401:
        return "Email o contraseña incorrectos.";
      case 403:
        return "El formulario expiró. Recargá la página e intentá de nuevo.";
      case 429:
        return "Demasiados intentos. Esperá unos minutos antes de volver a intentar.";
      case 503:
        return "El servicio está ocupado. Intentá de nuevo en unos segundos.";
    }
  }
  return "No pudimos iniciar sesión. Intentá de nuevo más tarde.";
}

function noSubscription(): () => void {
  return () => undefined;
}

function cameFromExpiredSession(): boolean {
  return new URLSearchParams(window.location.search).get("sesion") === "vencida";
}

/** `demoPassword`: si no está vacía, muestra los accesos rápidos de la demo (por defecto, la del build). */
export function LoginForm({ demoPassword = DEMO_PASSWORD }: { demoPassword?: string }) {
  const router = useRouter();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [totp, setTotp] = useState("");
  // Segundo paso solo para admins de plataforma con segundo factor (el backend lo pide con AUTH_MFA_REQUIRED).
  const [needsCode, setNeedsCode] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  // Llegó desde una sesión vencida (useSessionExpiredRedirect). En el servidor no hay URL: false.
  const expired = useSyncExternalStore(noSubscription, cameFromExpiredSession, () => false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (submitting) {
      return;
    }
    if (!email.trim() || !password) {
      setError("Completá el email y la contraseña.");
      return;
    }
    if (needsCode && !/^\d{6}$/.test(totp)) {
      setError("Ingresá los 6 dígitos de tu app autenticadora.");
      return;
    }
    await attempt(email.trim(), password, needsCode ? totp : undefined);
  }

  /** Acceso rápido de la demo: completa el formulario e ingresa (el admin luego pide su código). */
  async function quickLogin(account: string) {
    if (submitting) {
      return;
    }
    setEmail(account);
    setPassword(demoPassword);
    setTotp("");
    setNeedsCode(false);
    await attempt(account, demoPassword, undefined);
  }

  async function attempt(emailValue: string, passwordValue: string, code: string | undefined) {
    setError(null);
    setSubmitting(true);
    try {
      const me = await login(emailValue, passwordValue, code);
      router.replace(homeFor(me));
    } catch (err) {
      setSubmitting(false);
      setTotp("");
      if (err instanceof ApiError && err.code === "AUTH_MFA_REQUIRED") {
        setNeedsCode(true);
        return;
      }
      setPassword("");
      setNeedsCode(false);
      setError(
        code !== undefined && err instanceof ApiError && err.status === 401
          ? "El código o la contraseña no son correctos. Volvé a ingresarlos."
          : loginErrorMessage(err),
      );
    }
  }

  return (
    <>
      <form onSubmit={onSubmit} noValidate className="space-y-4">
        {expired && !error && (
          <p role="status" className="rounded-md bg-amber-50 p-2 text-sm text-amber-900">
            Tu sesión venció por inactividad. Ingresá de nuevo.
          </p>
        )}
        <div>
          <label htmlFor="email" className="mb-1 block text-sm font-medium">
            Email
          </label>
          <input
            id="email"
            name="email"
            type="email"
            autoComplete="username"
            maxLength={254}
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            className="w-full rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30"
          />
        </div>
        <div>
          <label htmlFor="password" className="mb-1 block text-sm font-medium">
            Contraseña
          </label>
          <input
            id="password"
            name="password"
            type="password"
            autoComplete="current-password"
            maxLength={128}
            required
            value={password}
            onChange={(e) => setPassword(e.target.value)}
            className="w-full rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30"
          />
        </div>
        {needsCode && (
          <div>
            <label htmlFor="totp" className="mb-1 block text-sm font-medium">
              Código de verificación
            </label>
            <input
              id="totp"
              name="totp"
              inputMode="numeric"
              autoComplete="one-time-code"
              pattern="[0-9]{6}"
              maxLength={6}
              autoFocus
              value={totp}
              onChange={(e) => setTotp(e.target.value.replace(/\D/g, ""))}
              className="w-full rounded-md border border-slate-300 px-3 py-2 tracking-widest focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30"
            />
            <p className="mt-1 text-xs text-slate-600">Los 6 dígitos que muestra tu app autenticadora.</p>
          </div>
        )}
        <p role="alert" aria-live="assertive" className="min-h-5 text-sm text-red-700">
          {error}
        </p>
        <button
          type="submit"
          disabled={submitting}
          className="w-full rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:cursor-not-allowed disabled:opacity-60"
        >
          {submitting ? "Ingresando…" : "Ingresar"}
        </button>
      </form>
      {demoPassword && (
        <section aria-labelledby="demo-title" className="mt-6 border-t border-slate-200 pt-4">
          <h2 id="demo-title" className="text-sm font-semibold">
            Cuentas de demostración
          </h2>
          <p className="mb-3 text-xs text-slate-600">
            Datos ficticios. Un clic completa el email y la contraseña e ingresa.
          </p>
          <ul className="space-y-2">
            {DEMO_ACCOUNTS.map((a) => (
              <li key={a.email}>
                <button
                  type="button"
                  disabled={submitting}
                  onClick={() => quickLogin(a.email)}
                  className="w-full rounded-md border border-slate-300 px-3 py-2 text-left text-sm hover:bg-slate-50 disabled:opacity-60"
                >
                  <span className="block font-medium">Ingresar como {a.label}</span>
                  <span className="block text-xs text-slate-600">
                    {a.email} · {a.detail}
                  </span>
                </button>
              </li>
            ))}
          </ul>
          <Link
            href="/kits"
            className="mt-3 block w-full rounded-md bg-emerald-700 px-3 py-2 text-center text-sm font-medium text-white hover:bg-emerald-800"
          >
            Entrar como comprador y ver las ofertas
          </Link>
        </section>
      )}
    </>
  );
}
