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

export function getMe(): Promise<Me> {
  return apiRequest<Me>("GET", "/auth/me");
}

export function login(email: string, password: string): Promise<Me> {
  return apiRequest<Me>("POST", "/auth/login", { email, password });
}

export function logout(): Promise<void> {
  return apiRequest<void>("POST", "/auth/logout");
}
