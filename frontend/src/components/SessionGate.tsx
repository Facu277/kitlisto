"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import { ApiError } from "@/lib/api";
import { getMe, isInstitution, isPlatformAdmin, logout, roleLabel, type Me } from "@/lib/session";
import { useSessionExpiredRedirect } from "@/lib/use-session-expiry";

const SessionContext = createContext<Me | null>(null);

/** Sesión actual. Solo para adaptar la interfaz: los permisos los aplica siempre el backend. */
export function useSession(): Me {
  const me = useContext(SessionContext);
  if (!me) {
    throw new Error("useSession fuera de SessionGate");
  }
  return me;
}

/** Accesos según el tipo de cuenta (solo interfaz: el backend responde 403 a lo que no corresponde). */
export function navLinks(me: Me): { href: string; label: string }[] {
  if (isInstitution(me)) {
    return [
      { href: "/", label: "Inicio" },
      { href: "/institution/structure", label: "Ciclos y grados" },
      { href: "/institution/lists", label: "Listas" },
    ];
  }
  const links = [
    { href: "/", label: "Inicio" },
    { href: "/catalog", label: "Catálogo" },
    { href: "/stores", label: "Sucursales" },
    { href: "/school-lists", label: "Listas escolares" },
    { href: "/offers", label: "Ofertas" },
    { href: "/orders", label: "Pedidos" },
    { href: "/inquiries", label: "Consultas" },
  ];
  return me.role === "BOOKSTORE_OWNER" ? [...links, { href: "/plan", label: "Plan" }] : links;
}

type State = { kind: "loading" } | { kind: "ready"; me: Me } | { kind: "error" };

/** Carga /auth/me; sin sesión (401) redirige a /login. Muestra la cabecera con la cuenta (librería o institución), rol y cierre de sesión. */
export function SessionGate({ children }: { children: ReactNode }) {
  const router = useRouter();
  useSessionExpiredRedirect();
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);
  const [logoutError, setLogoutError] = useState(false);
  const [loggingOut, setLoggingOut] = useState(false);

  useEffect(() => {
    let active = true;
    getMe()
      .then((me) => {
        if (!active) return;
        if (isPlatformAdmin(me)) {
          router.replace("/admin"); // el admin de plataforma tiene su propia área
        } else {
          setState({ kind: "ready", me });
        }
      })
      .catch((err: unknown) => {
        if (!active) return;
        if (err instanceof ApiError && err.status === 401) {
          router.replace("/login");
        } else {
          setState({ kind: "error" });
        }
      });
    return () => {
      active = false;
    };
  }, [router, attempt]);

  async function onLogout() {
    setLoggingOut(true);
    setLogoutError(false);
    try {
      await logout();
      router.replace("/login");
    } catch (err) {
      if (err instanceof ApiError && err.status === 401) {
        router.replace("/login"); // la sesión ya había expirado
      } else {
        setLogoutError(true);
        setLoggingOut(false);
      }
    }
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="p-8 text-center text-slate-600">
        Cargando…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert" className="p-8 text-center">
        <p className="mb-4 text-slate-700">No pudimos cargar tu sesión.</p>
        <button
          type="button"
          onClick={() => {
            setState({ kind: "loading" });
            setAttempt((n) => n + 1);
          }}
          className="rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100"
        >
          Reintentar
        </button>
      </div>
    );
  }

  const { me } = state;
  return (
    <SessionContext.Provider value={me}>
      <header className="border-b border-slate-200 bg-white">
        <div className="mx-auto flex max-w-5xl flex-wrap items-center justify-between gap-3 px-4 py-3">
          <div className="flex items-center gap-6">
            <span className="font-semibold">KitListo</span>
            <nav aria-label="Principal" className="flex gap-4 text-sm">
              {navLinks(me).map((link) => (
                <Link key={link.href} href={link.href} className="hover:underline">
                  {link.label}
                </Link>
              ))}
            </nav>
          </div>
          <div className="flex items-center gap-3 text-sm">
            <span>
              <span className="font-medium">{me.tenant.name}</span>
              <span className="text-slate-500"> · {roleLabel(me.role)}</span>
            </span>
            <Link href="/account/password" className="hover:underline">
              Contraseña
            </Link>
            <button
              type="button"
              onClick={onLogout}
              disabled={loggingOut}
              className="rounded-md border border-slate-300 px-3 py-1 hover:bg-slate-100 disabled:opacity-60"
            >
              Cerrar sesión
            </button>
          </div>
        </div>
        {logoutError && (
          <p role="alert" className="mx-auto max-w-5xl px-4 pb-3 text-sm text-red-700">
            No pudimos cerrar la sesión. Intentá de nuevo.
          </p>
        )}
      </header>
      <main className="mx-auto max-w-5xl px-4 py-6">{children}</main>
    </SessionContext.Provider>
  );
}
