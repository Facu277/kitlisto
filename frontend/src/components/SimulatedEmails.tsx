"use client";

import { useState } from "react";
import { errorMessage } from "@/lib/errors";
import { readSimulatedEmails, type SimulatedEmail } from "@/lib/simulated-emails";
import { TIME_ZONE } from "@/lib/time";

const BUTTON =
  "rounded-md bg-sky-700 px-4 py-2 text-sm font-medium text-white hover:bg-sky-800 disabled:cursor-not-allowed disabled:opacity-60";

function formatSentAt(iso: string): string {
  return new Date(iso).toLocaleString("es-AR", {
    timeZone: TIME_ZONE,
    day: "2-digit",
    month: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });
}

/**
 * Buzón simulado (6e): en local y demo no hay email real, así que los enlaces de invitación y de pedidos/consultas
 * solo se ven aquí. La lectura se pide a propósito (botón) porque queda auditada.
 */
export function SimulatedEmailsPanel() {
  const [emails, setEmails] = useState<SimulatedEmail[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [copied, setCopied] = useState<string | null>(null);

  async function load() {
    setBusy(true);
    setError(null);
    try {
      setEmails(await readSimulatedEmails());
    } catch (err) {
      setError(errorMessage(err, "No pudimos leer el buzón simulado."));
    } finally {
      setBusy(false);
    }
  }

  async function copy(email: SimulatedEmail) {
    try {
      await navigator.clipboard.writeText(window.location.origin + email.actionUrl);
      setCopied(email.actionUrl);
    } catch {
      setCopied(null);
    }
  }

  return (
    <section aria-labelledby="emails-title" className="space-y-4">
      <div>
        <h1 id="emails-title" className="text-xl font-semibold">
          Emails simulados
        </h1>
        <p className="text-sm text-slate-600">
          En este entorno no se envían emails: acá aparecen los últimos avisos con su enlace (por ejemplo, la invitación
          para activar una cuenta nueva). El destinatario se muestra enmascarado y nunca se incluye el texto de los
          mensajes. Cada lectura queda en la auditoría. El buzón se vacía cuando se reinicia el servidor.
        </p>
      </div>
      <button type="button" onClick={load} disabled={busy} className={BUTTON}>
        {emails ? "Actualizar" : "Mostrar los últimos emails"}
      </button>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      {emails && emails.length === 0 && <p className="text-slate-600">Todavía no se envió ningún email.</p>}
      {emails && emails.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <caption className="sr-only">Últimos emails simulados</caption>
            <thead className="bg-slate-50 text-xs uppercase text-slate-600">
              <tr>
                <th className="px-3 py-2">Enviado</th>
                <th className="px-3 py-2">Para</th>
                <th className="px-3 py-2">Asunto</th>
                <th className="px-3 py-2">Enlace</th>
              </tr>
            </thead>
            <tbody>
              {emails.map((e) => (
                <tr key={`${e.sentAt}-${e.actionUrl}`} className="border-t border-slate-100">
                  <td className="px-3 py-2 whitespace-nowrap">{formatSentAt(e.sentAt)}</td>
                  <td className="px-3 py-2">{e.recipient}</td>
                  <td className="px-3 py-2">{e.subject}</td>
                  <td className="px-3 py-2">
                    <a
                      href={e.actionUrl}
                      target="_blank"
                      rel="noreferrer"
                      className="text-sky-800 underline"
                      aria-label={`Abrir el enlace de «${e.subject}»`}
                    >
                      Abrir
                    </a>{" "}
                    ·{" "}
                    <button type="button" onClick={() => copy(e)} className="text-sky-800 underline">
                      {copied === e.actionUrl ? "Copiado" : "Copiar"}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      <p className="text-xs text-slate-600">
        Consejo: abrí un enlace de invitación en una ventana privada para no mezclarlo con tu sesión de admin.
      </p>
    </section>
  );
}
