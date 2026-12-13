import { apiRequest } from "./api";

/** Rol de la membresía activa (tenancy.TenantRole del backend). */
export type TenantRole = "BOOKSTORE_OWNER" | "BOOKSTORE_STAFF";

/** Contrato de GET /auth/me y de la respuesta de POST /auth/login (identity.auth.MeResponse). */
export interface Me {
  userId: string;
  email: string;
  displayName: string;
  membershipId: string;
  role: TenantRole;
  tenant: { id: string; name: string; slug: string };
}

const ROLE_LABELS: Record<TenantRole, string> = {
  BOOKSTORE_OWNER: "Propietario/a",
  BOOKSTORE_STAFF: "Personal",
};

export function roleLabel(role: string): string {
  return ROLE_LABELS[role as TenantRole] ?? "Sin rol";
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
