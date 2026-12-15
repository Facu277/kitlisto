"use client";

import Link from "next/link";
import { useCallback, useEffect, useState, type FormEvent } from "react";
import { Pagination } from "@/components/Pagination";
import { ApiError } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import { REPORT_REASON_LABELS } from "@/lib/messages";
import {
  CONVERSATION_KIND_LABELS,
  REPORTER_LABELS,
  REPORT_STATUS_LABELS,
  getReport,
  listReports,
  readReportMessages,
  resolveReport,
  type ReportOutcome,
  type ReportRow,
  type ReportStatus,
  type ReviewMessage,
} from "@/lib/moderation";
import { TIME_ZONE } from "@/lib/time";

const INPUT =
  "w-full rounded-md border border-slate-300 px-3 py-2 focus:border-sky-600 focus:outline-none focus:ring-2 focus:ring-sky-600/30";
const BUTTON =
  "rounded-md bg-sky-700 px-4 py-2 text-sm font-medium text-white hover:bg-sky-800 disabled:cursor-not-allowed disabled:opacity-60";
const SECONDARY = "rounded-md border border-slate-300 px-3 py-1.5 text-sm hover:bg-slate-100 disabled:opacity-60";

function formatDateTime(iso: string | null): string {
  if (!iso) return "—";
  return new Date(iso).toLocaleString("es-AR", {
    timeZone: TIME_ZONE,
    day: "2-digit",
    month: "2-digit",
    year: "numeric",
    hour: "2-digit",
    minute: "2-digit",
  });
}

function StatusBadge({ status }: { status: ReportStatus }) {
  const color =
    status === "OPEN"
      ? "bg-amber-100 text-amber-900"
      : status === "ACTION_TAKEN"
        ? "bg-red-100 text-red-900"
        : "bg-slate-100 text-slate-800";
  return <span className={`rounded px-2 py-0.5 text-xs font-medium ${color}`}>{REPORT_STATUS_LABELS[status]}</span>;
}

/** Bandeja de denuncias: solo metadatos (nunca el texto de los mensajes ni datos del comprador). */
export function ReportList() {
  const [status, setStatus] = useState<ReportStatus | "">("OPEN");
  const [page, setPage] = useState(0);
  const [data, setData] = useState<PageResult<ReportRow> | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    listReports(status, page)
      .then((result) => {
        if (!active) return;
        setError(null);
        setData(result);
      })
      .catch((err: unknown) => {
        if (active) setError(errorMessage(err, "No pudimos cargar las denuncias."));
      });
    return () => {
      active = false;
    };
  }, [status, page]);

  return (
    <section aria-labelledby="reports-title" className="space-y-4">
      <div>
        <h1 id="reports-title" className="text-xl font-semibold">
          Denuncias
        </h1>
        <p className="text-sm text-slate-600">
          Conversaciones denunciadas por un comprador o una librería. Acá solo se ven metadatos; el texto se lee desde
          el detalle mientras la denuncia está abierta, y esa lectura queda registrada.
        </p>
      </div>
      <div className="max-w-xs">
        <label htmlFor="report-status" className="mb-1 block text-xs font-medium">
          Estado
        </label>
        <select
          id="report-status"
          value={status}
          onChange={(e) => {
            setPage(0);
            setStatus(e.target.value as ReportStatus | "");
          }}
          className={INPUT}
        >
          <option value="">Todas</option>
          {(Object.keys(REPORT_STATUS_LABELS) as ReportStatus[]).map((s) => (
            <option key={s} value={s}>
              {REPORT_STATUS_LABELS[s]}
            </option>
          ))}
        </select>
      </div>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      {!data && !error && (
        <p role="status" className="text-slate-600">
          Cargando denuncias…
        </p>
      )}
      {data && data.items.length === 0 && <p className="text-slate-600">No hay denuncias con este filtro.</p>}
      {data && data.items.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="w-full text-left text-sm">
            <thead className="bg-slate-50 text-xs uppercase text-slate-600">
              <tr>
                <th className="px-3 py-2">Fecha</th>
                <th className="px-3 py-2">Cuenta</th>
                <th className="px-3 py-2">Conversación</th>
                <th className="px-3 py-2">Denunció</th>
                <th className="px-3 py-2">Motivo</th>
                <th className="px-3 py-2">Estado</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((r) => (
                <tr key={r.id} className="border-t border-slate-100">
                  <td className="px-3 py-2">
                    <Link href={`/admin/reports/${r.id}`} className="font-medium text-sky-800 underline">
                      {formatDateTime(r.createdAt)}
                    </Link>
                  </td>
                  <td className="px-3 py-2">{r.accountName ?? "—"}</td>
                  <td className="px-3 py-2">{CONVERSATION_KIND_LABELS[r.kind] ?? r.kind}</td>
                  <td className="px-3 py-2">{REPORTER_LABELS[r.reporter]}</td>
                  <td className="px-3 py-2">{REPORT_REASON_LABELS[r.reason]}</td>
                  <td className="px-3 py-2">
                    <StatusBadge status={r.status} />
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {data && <Pagination page={data.page} totalPages={data.totalPages} onChange={setPage} />}
    </section>
  );
}

type DetailState = { kind: "loading" } | { kind: "ready"; report: ReportRow } | { kind: "error"; notFound: boolean };

/** Detalle de una denuncia: metadatos, lectura auditada del texto (solo abierta) y resolución. */
export function ReportDetailPanel({ id }: { id: string }) {
  const [state, setState] = useState<DetailState>({ kind: "loading" });
  const [messages, setMessages] = useState<ReviewMessage[] | null>(null);
  const [reading, setReading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const load = useCallback(() => {
    getReport(id)
      .then((report) => setState({ kind: "ready", report }))
      .catch((err: unknown) => setState({ kind: "error", notFound: err instanceof ApiError && err.status === 404 }));
  }, [id]);

  useEffect(load, [load]);

  async function readMessages() {
    setReading(true);
    setError(null);
    try {
      const result = await readReportMessages(id);
      setMessages(result.messages);
      setState({ kind: "ready", report: result.report });
    } catch (err) {
      setError(errorMessage(err, "No pudimos cargar los mensajes."));
      load();
    } finally {
      setReading(false);
    }
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando denuncia…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        {state.notFound
          ? "La denuncia no existe (quizás se borró junto con el pedido)."
          : "No pudimos cargar la denuncia."}
      </p>
    );
  }
  const r = state.report;
  const open = r.status === "OPEN";
  return (
    <div className="space-y-4">
      <div>
        <Link href="/admin/reports" className="text-sm text-sky-800 underline">
          ← Denuncias
        </Link>
        <h1 className="mt-1 text-xl font-semibold">
          Denuncia de {REPORTER_LABELS[r.reporter].toLowerCase()} · <StatusBadge status={r.status} />
        </h1>
      </div>
      <dl className="grid gap-x-6 gap-y-2 rounded-lg border border-slate-200 bg-white p-4 text-sm sm:grid-cols-2">
        <div>
          <dt className="text-slate-600">Cuenta</dt>
          <dd>
            {r.accountName ?? "—"}{" "}
            <Link href={`/admin/tenants/${r.accountId}`} className="text-sky-800 underline">
              ver cuenta
            </Link>
          </dd>
        </div>
        <div>
          <dt className="text-slate-600">Conversación</dt>
          <dd>
            {CONVERSATION_KIND_LABELS[r.kind] ?? r.kind}
            {r.offerTitle && ` sobre ${r.offerTitle}`} · iniciada el {formatDateTime(r.conversationCreatedAt)}
          </dd>
        </div>
        <div>
          <dt className="text-slate-600">Motivo</dt>
          <dd>{REPORT_REASON_LABELS[r.reason]}</dd>
        </div>
        <div>
          <dt className="text-slate-600">Recibida</dt>
          <dd>{formatDateTime(r.createdAt)}</dd>
        </div>
        <div>
          <dt className="text-slate-600">Denuncias abiertas en esta conversación</dt>
          <dd>{r.openReportsOnConversation}</dd>
        </div>
        <div>
          <dt className="text-slate-600">Cerrada por moderación</dt>
          <dd>{r.moderationClosedAt ? formatDateTime(r.moderationClosedAt) : "No"}</dd>
        </div>
        {!open && (
          <>
            <div>
              <dt className="text-slate-600">Resuelta</dt>
              <dd>{formatDateTime(r.resolvedAt)}</dd>
            </div>
            <div>
              <dt className="text-slate-600">Nota</dt>
              <dd>{r.resolutionNote ?? "—"}</dd>
            </div>
          </>
        )}
      </dl>

      <section aria-labelledby="review-title" className="space-y-3 rounded-lg border border-slate-200 bg-white p-4">
        <h2 id="review-title" className="font-semibold">
          Mensajes
        </h2>
        {!open && (
          <p className="text-sm text-slate-600">
            La denuncia está resuelta: la administración ya no tiene acceso al texto de esta conversación.
          </p>
        )}
        {open && r.messagesDeleted && (
          <p className="text-sm text-slate-600">Los mensajes se borraron al vencer el plazo de conservación.</p>
        )}
        {open && !messages && (
          <div className="space-y-2">
            <p className="text-sm text-slate-700">
              Leer los mensajes queda registrado en la auditoría con tu usuario. Hacelo solo para revisar esta denuncia.
            </p>
            <button type="button" onClick={readMessages} disabled={reading} className={BUTTON}>
              {reading ? "Cargando…" : "Ver mensajes"}
            </button>
          </div>
        )}
        {open && messages && messages.length === 0 && <p className="text-sm text-slate-600">No hay mensajes.</p>}
        {open && messages && messages.length > 0 && (
          <ol className="space-y-2" aria-label="Mensajes denunciados">
            {messages.map((m) => (
              <li key={m.id} className="max-w-prose rounded-md bg-slate-100 p-2 text-sm">
                <p className="text-xs text-slate-600">
                  {REPORTER_LABELS[m.author]} · {formatDateTime(m.createdAt)}
                </p>
                <p className="whitespace-pre-wrap break-words">{m.body}</p>
              </li>
            ))}
          </ol>
        )}
        {error && (
          <p role="alert" className="text-red-700">
            {error}
          </p>
        )}
      </section>

      {open && (
        <ResolveForm
          id={r.id}
          onResolved={(report) => {
            setMessages(null);
            setState({ kind: "ready", report });
          }}
        />
      )}
    </div>
  );
}

function ResolveForm({ id, onResolved }: { id: string; onResolved: (report: ReportRow) => void }) {
  const [outcome, setOutcome] = useState<ReportOutcome>("DISMISSED");
  const [note, setNote] = useState("");
  const [close, setClose] = useState(false);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (close && !window.confirm("¿Cerrar la conversación? Ninguna de las partes podrá volver a escribir.")) return;
    setSending(true);
    setError(null);
    try {
      onResolved(await resolveReport(id, outcome, note, close));
    } catch (err) {
      setError(errorMessage(err, "No pudimos resolver la denuncia."));
    } finally {
      setSending(false);
    }
  }

  return (
    <form
      onSubmit={onSubmit}
      aria-labelledby="resolve-title"
      className="space-y-3 rounded-lg border border-slate-200 bg-white p-4 text-sm"
    >
      <h2 id="resolve-title" className="font-semibold">
        Resolver
      </h2>
      <p className="text-slate-600">
        Se resuelven todas las denuncias abiertas de esta conversación. Después ya no vas a poder leer los mensajes.
      </p>
      <fieldset className="space-y-1">
        <legend className="font-medium">Decisión</legend>
        {(["DISMISSED", "ACTION_TAKEN"] as ReportOutcome[]).map((o) => (
          <label key={o} className="flex items-center gap-2">
            <input type="radio" name="outcome" value={o} checked={outcome === o} onChange={() => setOutcome(o)} />
            {o === "DISMISSED" ? "Desestimar" : "Se tomaron medidas"}
          </label>
        ))}
      </fieldset>
      <label className="flex items-center gap-2">
        <input type="checkbox" checked={close} onChange={(e) => setClose(e.target.checked)} />
        Cerrar la conversación (nadie puede volver a escribir; ambas partes siguen viendo lo que había)
      </label>
      <div>
        <label htmlFor="resolve-note" className="mb-1 block font-medium">
          Nota interna (opcional)
        </label>
        <textarea
          id="resolve-note"
          value={note}
          onChange={(e) => setNote(e.target.value)}
          maxLength={300}
          rows={2}
          className={INPUT}
        />
        <p className="text-xs text-slate-600">No copies texto de los mensajes ni datos personales.</p>
      </div>
      <div className="flex gap-2">
        <button type="submit" disabled={sending} className={BUTTON}>
          {sending ? "Guardando…" : "Resolver denuncia"}
        </button>
        <Link href="/admin/reports" className={SECONDARY}>
          Volver
        </Link>
      </div>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </form>
  );
}
