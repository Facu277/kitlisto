"use client";

import { useEffect } from "react";
import { useRouter } from "next/navigation";
import { SESSION_EXPIRED_EVENT } from "@/lib/api";

/** Ruta del login cuando la sesión venció: el formulario muestra el aviso. */
export const EXPIRED_LOGIN_PATH = "/login?sesion=vencida";

/** Lleva al login (con aviso) cuando una solicitud responde que la sesión venció. */
export function useSessionExpiredRedirect(): void {
  const router = useRouter();
  useEffect(() => {
    const onExpired = () => router.replace(EXPIRED_LOGIN_PATH);
    window.addEventListener(SESSION_EXPIRED_EVENT, onExpired);
    return () => window.removeEventListener(SESSION_EXPIRED_EVENT, onExpired);
  }, [router]);
}
