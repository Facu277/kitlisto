import { apiRequest } from "@/lib/api";

/** Cuenta propia (Fase 6a): activación con el enlace de invitación y cambio de contraseña. */

export const MIN_PASSWORD = 12;
export const MAX_PASSWORD = 128;

export interface InvitationView {
  displayName: string;
  tenantName: string;
  expiresAt: string;
}

const TOKEN_HEADER = "X-Invitation-Token";

/** El enlace viaja en una cabecera, nunca en la URL de la API. */
export function getInvitation(token: string): Promise<InvitationView> {
  return apiRequest("GET", "/account/invitations/current", undefined, { [TOKEN_HEADER]: token });
}

export function acceptInvitation(token: string, password: string): Promise<void> {
  return apiRequest("POST", "/account/invitations/current/accept", { password }, { [TOKEN_HEADER]: token });
}

export function changePassword(currentPassword: string, newPassword: string): Promise<void> {
  return apiRequest("POST", "/account/password", { currentPassword, newPassword });
}

/** Validación local (el backend vuelve a validar): longitud entre 12 y 128 y confirmación igual. */
export function passwordProblem(password: string, confirmation: string): string | null {
  if (password.length < MIN_PASSWORD || password.length > MAX_PASSWORD) {
    return `La contraseña debe tener entre ${MIN_PASSWORD} y ${MAX_PASSWORD} caracteres.`;
  }
  if (password !== confirmation) {
    return "Las contraseñas no coinciden.";
  }
  return null;
}
