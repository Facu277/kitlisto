import { apiRequest } from "./api";

/** Rol de la membresía activa (tenancy.TenantRole del backend). */
export type TenantRole = "BOOKSTORE_OWNER" | "BOOKSTORE_STAFF" | "INSTITUTION_ADMIN";

/** Tipo de cuenta (tenancy.TenantKind). Inmutable en el backend. */
export type TenantKind = "BOOKSTORE" | "INSTITUTION";

/** Contrato de GET /auth/me y de la respuesta de POST /auth/login (identity.auth.MeResponse). */
export interface Me {
  userId: string;
  email: string;
  displayName: string;
  membershipId: string;
  role: TenantRole;
  tenant: { id: string; name: string; slug: string; kind: TenantKind; status: string };
}

/**
 * Sesión de un admin de plataforma (6a): sin cuenta ni membresía. `mfaSetupRequired`: todavía debe configurar el
 * segundo factor; hasta entonces el backend no le da acceso de administración.
 */
export interface AdminMe {
  userId: string;
  email: string;
  displayName: string;
  membershipId: null;
  role: "PLATFORM_ADMIN";
  tenant: null;
  mfaSetupRequired: boolean;
}

/** Respuesta de /auth/me o del login: cuenta de librería/institución o admin de plataforma. */
export type AnyMe = Me | AdminMe;

export function isPlatformAdmin(me: AnyMe): me is AdminMe {
  return me.role === "PLATFORM_ADMIN";
}

const ROLE_LABELS: Record<TenantRole, string> = {
  BOOKSTORE_OWNER: "Propietario/a",
  BOOKSTORE_STAFF: "Personal",
  INSTITUTION_ADMIN: "Administración de institución",
};

export function roleLabel(role: string): string {
  return ROLE_LABELS[role as TenantRole] ?? "Sin rol";
}

/** Solo para adaptar la interfaz: el backend decide qué puede hacer cada cuenta. */
export function isInstitution(me: Me): boolean {
  return me.tenant.kind === "INSTITUTION";
}

/** Una institución solo puede publicar listas si la plataforma la verificó. */
export function isVerified(me: Me): boolean {
  return me.tenant.status === "VERIFIED";
}

export function getMe(): Promise<AnyMe> {
  return apiRequest<AnyMe>("GET", "/auth/me");
}

/** `totpCode`: solo para admins de plataforma con segundo factor (el backend responde AUTH_MFA_REQUIRED si falta). */
export function login(email: string, password: string, totpCode?: string): Promise<AnyMe> {
  return apiRequest<AnyMe>("POST", "/auth/login", totpCode ? { email, password, totpCode } : { email, password });
}

/** Destino tras iniciar sesión según el tipo de cuenta. */
export function homeFor(me: AnyMe): string {
  if (isPlatformAdmin(me)) return "/admin";
  return "/";
}

export function logout(): Promise<void> {
  return apiRequest<void>("POST", "/auth/logout");
}
