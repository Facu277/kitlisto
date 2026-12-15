import { apiRequest } from "@/lib/api";

/** Buzón del email simulado (6e). Solo admin; cada lectura queda auditada en el backend. */
export interface SimulatedEmail {
  /** Enmascarado (p. ej. o***@e***.test). */
  recipient: string;
  template: string;
  subject: string;
  /** Ruta interna del enlace del email (p. ej. /activar/…, /kits/pedido/…). */
  actionUrl: string;
  sentAt: string;
}

export function readSimulatedEmails(limit = 50): Promise<SimulatedEmail[]> {
  return apiRequest<SimulatedEmail[]>("POST", `/admin/simulated-emails/read?limit=${limit}`);
}
