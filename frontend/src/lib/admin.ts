import { apiRequest } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import type { Plan } from "@/lib/plans";
import type { AdminMe } from "@/lib/session";

/** Administración de la plataforma (Fase 6a). Solo para PLATFORM_ADMIN con segundo factor; el backend lo impone. */

export type AccountKind = "BOOKSTORE" | "INSTITUTION";
export type AccountStatus = "PENDING" | "VERIFIED" | "SUSPENDED";
export type InvitationState = "ACCEPTED" | "PENDING" | "EXPIRED" | "NONE";
export type StatusReason =
  | "DOCUMENTACION_VERIFICADA"
  | "DOCUMENTACION_PENDIENTE"
  | "INCUMPLIMIENTO"
  | "PEDIDO_DEL_TITULAR"
  | "SEGURIDAD"
  | "REVISION_SUPERADA"
  | "OTRO";

export const KIND_LABELS: Record<AccountKind, string> = { BOOKSTORE: "Librería", INSTITUTION: "Institución" };
export const STATUS_LABELS: Record<AccountStatus, string> = {
  PENDING: "Pendiente",
  VERIFIED: "Verificada",
  SUSPENDED: "Suspendida",
};
export const INVITATION_LABELS: Record<InvitationState, string> = {
  ACCEPTED: "Cuenta activada",
  PENDING: "Invitación pendiente",
  EXPIRED: "Invitación vencida",
  NONE: "Sin invitación",
};
export const REASON_LABELS: Record<StatusReason, string> = {
  DOCUMENTACION_VERIFICADA: "Documentación verificada",
  DOCUMENTACION_PENDIENTE: "Documentación pendiente",
  INCUMPLIMIENTO: "Incumplimiento de las condiciones",
  PEDIDO_DEL_TITULAR: "Pedido del titular",
  SEGURIDAD: "Seguridad",
  REVISION_SUPERADA: "Revisión superada",
  OTRO: "Otro (requiere nota)",
};
export const ROLE_LABELS: Record<string, string> = {
  BOOKSTORE_OWNER: "Responsable de librería",
  BOOKSTORE_STAFF: "Personal",
  INSTITUTION_ADMIN: "Administración de institución",
};

export interface AdminTenant {
  id: string;
  name: string;
  slug: string;
  kind: AccountKind;
  status: AccountStatus;
  /** Plan simulado (6c); en instituciones no se usa. */
  plan: Plan;
  createdAt: string;
  verifiedAt: string | null;
  responsibleId: string | null;
  responsibleName: string | null;
  responsibleEmail: string | null;
  responsibleStatus: string | null;
  invitation: InvitationState;
}

export interface AdminMember {
  userId: string;
  displayName: string;
  email: string;
  role: string;
  status: "ACTIVE" | "DISABLED";
  invitation: InvitationState;
}

export interface TenantDetail {
  tenant: AdminTenant;
  members: AdminMember[];
}

export interface NewTenant {
  kind: AccountKind;
  name: string;
  slug: string;
  responsibleName: string;
  responsibleEmail: string;
  verified: boolean;
}

export interface AuditEntry {
  id: string;
  createdAt: string;
  accountId: string | null;
  accountName: string | null;
  actorType: string;
  actorUserId: string | null;
  action: string;
  entityType: string | null;
  entityId: string | null;
  outcome: "SUCCESS" | "FAILURE" | "DENIED";
  requestId: string | null;
  metadata: Record<string, unknown>;
}

export interface TenantFilters {
  kind?: AccountKind | "";
  status?: AccountStatus | "";
  q?: string;
  page?: number;
}

export interface AuditFilters {
  account?: string;
  action?: string;
  outcome?: string;
  from?: string;
  to?: string;
  page?: number;
}

function query(params: Record<string, string | number | undefined>): string {
  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== "") search.set(key, String(value));
  }
  const text = search.toString();
  return text ? `?${text}` : "";
}

export function listTenants(filters: TenantFilters): Promise<PageResult<AdminTenant>> {
  return apiRequest("GET", `/admin/tenants${query({ ...filters, size: 20 })}`);
}

export function getTenant(id: string): Promise<TenantDetail> {
  return apiRequest("GET", `/admin/tenants/${encodeURIComponent(id)}`);
}

export function createTenant(body: NewTenant): Promise<TenantDetail> {
  return apiRequest("POST", "/admin/tenants", body);
}

export type TenantAction = "verify" | "suspend" | "reactivate";

export function changeTenantStatus(id: string, action: TenantAction, reason: StatusReason, note: string) {
  return apiRequest<TenantDetail>("POST", `/admin/tenants/${encodeURIComponent(id)}/${action}`, {
    reason,
    note: note.trim() || null,
  });
}

export function resendInvitation(id: string): Promise<TenantDetail> {
  return apiRequest("POST", `/admin/tenants/${encodeURIComponent(id)}/invitation`);
}

export function setUserEnabled(userId: string, enabled: boolean, reason: StatusReason, note: string) {
  return apiRequest<void>("POST", `/admin/users/${encodeURIComponent(userId)}/${enabled ? "enable" : "disable"}`, {
    reason,
    note: note.trim() || null,
  });
}

export function searchAudit(filters: AuditFilters): Promise<PageResult<AuditEntry>> {
  return apiRequest("GET", `/admin/audit${query({ ...filters, size: 50 })}`);
}

/** Alta del segundo factor: el secreto se muestra una sola vez para cargarlo a mano en la app autenticadora. */
export interface MfaSetup {
  secret: string;
  otpauthUri: string;
}

export function startMfaSetup(): Promise<MfaSetup> {
  return apiRequest("POST", "/auth/mfa/setup");
}

export function confirmMfa(code: string): Promise<AdminMe> {
  return apiRequest("POST", "/auth/mfa/confirm", { code });
}
