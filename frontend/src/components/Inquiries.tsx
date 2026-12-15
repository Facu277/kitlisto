"use client";

import Link from "next/link";
import { useEffect, useId, useMemo, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import type { PageResult } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import {
  bookstoreInquiries,
  bookstoreInquiry,
  bookstoreInquiryClose,
  bookstoreInquiryPost,
  bookstoreInquiryRead,
  bookstoreInquiryReport,
  buyerInquiryClose,
  buyerInquiryPost,
  buyerInquiryRead,
  buyerInquiryReport,
  createInquiry,
  currentInquiry,
  INQUIRY_STATUS_LABELS,
  inquiryLinkPath,
  resendInquiryLinks,
  type CreatedInquiry,
  type Inquiry,
  type InquiryStatus,
  type InquirySummary,
} from "@/lib/inquiries";
import { MAX_MESSAGE_LENGTH } from "@/lib/messages";
import { Conversation, type ConversationCalls } from "./Messages";
import { Pagination } from "./Pagination";
import { TIME_ZONE } from "@/lib/time";

const INPUT = "rounded-md border border-slate-300 px-3 py-2";
const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";
const SECONDARY = "rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100 disabled:opacity-50";

type Load<T> = { kind: "loading" } | { kind: "ready"; data: T } | { kind: "error"; notFound: boolean };

function failed(err: unknown): { kind: "error"; notFound: boolean } {
  return { kind: "error", notFound: err instanceof ApiError && err.status === 404 };
}

function formatDateTime(iso: string): string {
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("es-AR", {
        timeZone: TIME_ZONE,
        day: "2-digit",
        month: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
      });
}

/** Mensaje del backend para datos inválidos (texto seguro del servidor) o el genérico por código. */
function inquiryError(err: unknown, fallback: string): string {
  if (err instanceof ApiError && err.code === "INQUIRY_INVALID" && typeof err.problem?.detail === "string") {
    return err.problem.detail;
  }
  return errorMessage(err, fallback);
}

const BUYER_EMPTY = "Todavía no hay mensajes.";
const CLOSED_TEXT = "La consulta está cerrada. Si necesitás algo más, podés hacer una consulta nueva desde la oferta.";

// ---------------------------------------------------------------- comprador

/** Formulario "Hacer una consulta" de la ficha pública de una oferta. Email obligatorio: es la vía del aviso. */
export function InquiryForm({ offerId, sellerName }: { offerId: string; sellerName: string }) {
  const [open, setOpen] = useState(false);
  const [name, setName] = useState("");
  const [email, setEmail] = useState("");
  const [body, setBody] = useState("");
  const [accept, setAccept] = useState(false);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<CreatedInquiry | null>(null);
  // Una clave por intento de envío: si la red falla y se reintenta, el backend devuelve la misma consulta.
  const [key, setKey] = useState(() => crypto.randomUUID());
  const termsId = useId();

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (name.trim().length < 2) return setError("Ingresá tu nombre.");
    if (!email.trim()) return setError("Ingresá tu email: es la forma de avisarte cuando la librería responda.");
    if (!body.trim()) return setError("Escribí tu consulta.");
    if (!accept) return setError("Para enviar la consulta tenés que aceptar el aviso de privacidad.");
    setSending(true);
    try {
      setCreated(
        await createInquiry(
          { offerId, buyerName: name.trim(), buyerEmail: email.trim(), body: body.trim(), acceptTerms: true },
          key,
        ),
      );
    } catch (err) {
      if (err instanceof ApiError && err.status >= 400 && err.status < 500) setKey(crypto.randomUUID());
      setError(inquiryError(err, "No pudimos enviar la consulta. Intentá de nuevo."));
    } finally {
      setSending(false);
    }
  }

  if (created) return <InquiryCreated created={created} />;
  if (!open) {
    return (
      <div className="rounded-lg border border-slate-200 bg-white p-4">
        <p className="text-sm text-slate-700">¿Tenés una duda sobre este kit antes de pedirlo?</p>
        <button type="button" onClick={() => setOpen(true)} className={`${SECONDARY} mt-2`}>
          Hacer una consulta a {sellerName}
        </button>
      </div>
    );
  }
  return (
    <form
      onSubmit={onSubmit}
      noValidate
      aria-labelledby="consulta"
      className="space-y-3 rounded-lg border border-slate-200 bg-white p-4"
    >
      <h2 id="consulta" className="text-lg font-semibold">
        Consulta a {sellerName}
      </h2>
      <p className="text-sm text-slate-600">
        No compartas datos de alumnos (nombre, DNI, curso): no hacen falta para consultar.
      </p>
      <div className="flex flex-wrap gap-3">
        <label className="flex min-w-48 flex-1 flex-col text-sm">
          Tu nombre
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            maxLength={80}
            autoComplete="name"
            className={INPUT}
          />
        </label>
        <label className="flex min-w-56 flex-1 flex-col text-sm">
          Email
          <input
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            maxLength={254}
            autoComplete="email"
            className={INPUT}
          />
        </label>
      </div>
      <label className="flex flex-col text-sm">
        Tu consulta
        <textarea
          value={body}
          onChange={(e) => setBody(e.target.value)}
          maxLength={MAX_MESSAGE_LENGTH}
          rows={4}
          className={INPUT}
        />
      </label>
      {/* Texto provisional: el aviso de privacidad y el plazo de retención están PENDIENTES de revisión legal. */}
      <div id={termsId} className="rounded-md bg-slate-50 p-3 text-xs text-slate-700">
        <p className="font-medium">Aviso de privacidad (versión provisional)</p>
        <ul className="ml-4 list-disc">
          <li>Tu nombre, tu email y los mensajes se comparten con {sellerName} solo para responder esta consulta.</li>
          <li>Te avisamos por email cuando haya respuesta; el aviso no incluye el texto de los mensajes.</li>
          <li>La consulta se cierra tras 30 días sin actividad y se borra a los 180 días de la última actividad.</li>
        </ul>
      </div>
      <label className="flex items-start gap-2 text-sm">
        <input
          type="checkbox"
          checked={accept}
          onChange={(e) => setAccept(e.target.checked)}
          aria-describedby={termsId}
          className="mt-1"
        />
        Acepto el aviso de privacidad
      </label>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      <div className="flex gap-2">
        <button type="submit" disabled={sending} className={PRIMARY}>
          {sending ? "Enviando…" : "Enviar consulta"}
        </button>
        <button type="button" onClick={() => setOpen(false)} className={SECONDARY}>
          Cancelar
        </button>
      </div>
    </form>
  );
}

/** Confirmación con el enlace privado: también se envía por email. */
function InquiryCreated({ created }: { created: CreatedInquiry }) {
  const [copied, setCopied] = useState(false);
  const path = inquiryLinkPath(created.accessToken);
  const url = typeof window === "undefined" ? path : `${window.location.origin}${path}`;

  async function copy() {
    try {
      await navigator.clipboard.writeText(url);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  }

  return (
    <section
      aria-labelledby="consulta-enviada"
      className="space-y-3 rounded-lg border border-emerald-300 bg-emerald-50 p-4"
    >
      <h2 id="consulta-enviada" className="text-lg font-semibold">
        Consulta enviada
      </h2>
      <p>
        Te avisamos por email cuando {created.inquiry.sellerName} responda. Guardá este enlace privado para ver la
        conversación (también te lo enviamos por email):
      </p>
      <p className="break-all rounded-md bg-white p-2 font-mono text-sm">{url}</p>
      <div className="flex flex-wrap gap-2">
        <Link href={path} className={PRIMARY}>
          Ver mi consulta
        </Link>
        <button type="button" onClick={copy} className={SECONDARY}>
          {copied ? "Enlace copiado" : "Copiar enlace"}
        </button>
      </div>
    </section>
  );
}

function buyerCalls(token: string): ConversationCalls {
  return {
    load: () => currentInquiry(token),
    post: (body) => buyerInquiryPost(token, body),
    read: () => buyerInquiryRead(token),
    report: (reason) => buyerInquiryReport(token, reason),
  };
}

/** Consulta vista con el enlace privado. */
export function BuyerInquiry({ token }: { token: string }) {
  const [state, setState] = useState<Load<Inquiry>>({ kind: "loading" });
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const calls = useMemo(() => buyerCalls(token), [token]);

  useEffect(() => {
    let active = true;
    currentInquiry(token)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState(failed(err));
      });
    return () => {
      active = false;
    };
  }, [token]);

  async function close() {
    if (!window.confirm("¿Cerrar la consulta? Ya no se podrán enviar mensajes.")) return;
    setClosing(true);
    setError(null);
    try {
      setState({ kind: "ready", data: await buyerInquiryClose(token) });
    } catch (err) {
      setError(errorMessage(err, "No pudimos cerrar la consulta. Intentá de nuevo."));
    } finally {
      setClosing(false);
    }
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando consulta…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert" className="space-y-3">
        <p className="text-red-700">
          {state.notFound
            ? "Este enlace no es válido o ya no funciona (quizás pediste uno nuevo, o la consulta se borró)."
            : "No pudimos cargar la consulta."}
        </p>
        {state.notFound && <ResendInquiryLinksForm />}
      </div>
    );
  }
  const inquiry = state.data;
  return (
    <div className="space-y-4">
      <div>
        <h1 className="text-2xl font-semibold">Consulta a {inquiry.sellerName}</h1>
        <p className="text-slate-600">
          Sobre{" "}
          <Link href={`/kits/oferta/${inquiry.offerId}`} className="text-sky-800 underline">
            {inquiry.offerTitle}
          </Link>{" "}
          · {INQUIRY_STATUS_LABELS[inquiry.status]}
        </p>
      </div>
      <Conversation
        key={inquiry.status}
        calls={calls}
        own="BUYER"
        otherLabel="Librería"
        writeLabel="Escribir a la librería"
        reloadKey={`${token}|${inquiry.status}`}
        emptyText={BUYER_EMPTY}
        closedText={CLOSED_TEXT}
      />
      {inquiry.writable && (
        <button type="button" onClick={close} disabled={closing} className={SECONDARY}>
          {closing ? "Cerrando…" : "Cerrar la consulta"}
        </button>
      )}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </div>
  );
}

/** Reenvío de enlaces de consultas abiertas: la respuesta es siempre la misma. */
export function ResendInquiryLinksForm() {
  const [email, setEmail] = useState("");
  const [sending, setSending] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (!email.trim()) return setError("Ingresá el email que dejaste al consultar.");
    setSending(true);
    try {
      await resendInquiryLinks(email);
      setDone(true);
    } catch (err) {
      setError(errorMessage(err, "No pudimos procesar la solicitud. Intentá de nuevo en unos minutos."));
    } finally {
      setSending(false);
    }
  }

  if (done) {
    return (
      <p role="status" className="rounded-md bg-slate-50 p-3 text-sm">
        Si tenés consultas abiertas con ese email, te enviamos enlaces nuevos. Los enlaces anteriores dejan de
        funcionar.
      </p>
    );
  }
  return (
    <form onSubmit={onSubmit} noValidate className="space-y-2 rounded-lg border border-slate-200 bg-white p-4">
      <h2 className="font-semibold">¿Perdiste el enlace de tu consulta?</h2>
      <p className="text-sm text-slate-600">Ingresá el email que dejaste y te enviamos enlaces nuevos.</p>
      <label className="flex max-w-md flex-col text-sm">
        Email
        <input
          type="email"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          maxLength={254}
          autoComplete="email"
          className={INPUT}
        />
      </label>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      <button type="submit" disabled={sending} className={PRIMARY}>
        {sending ? "Enviando…" : "Enviarme enlaces nuevos"}
      </button>
    </form>
  );
}

// ---------------------------------------------------------------- librería

const FILTERS: (InquiryStatus | null)[] = ["OPEN", "CLOSED", null];

/** Bandeja de consultas de la librería. */
export function BookstoreInquiryList() {
  const [status, setStatus] = useState<InquiryStatus | null>("OPEN");
  const [page, setPage] = useState(0);
  const [state, setState] = useState<Load<PageResult<InquirySummary>>>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    bookstoreInquiries(status, page)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch(() => {
        if (active) setState({ kind: "error", notFound: false });
      });
    return () => {
      active = false;
    };
  }, [status, page]);

  return (
    <div className="space-y-4">
      <label className="flex w-fit flex-col text-sm">
        Estado
        <select
          value={status ?? ""}
          onChange={(e) => {
            setState({ kind: "loading" });
            setPage(0);
            setStatus((e.target.value || null) as InquiryStatus | null);
          }}
          className={INPUT}
        >
          {FILTERS.map((f) => (
            <option key={f ?? "all"} value={f ?? ""}>
              {f ? `${INQUIRY_STATUS_LABELS[f]}s` : "Todas"}
            </option>
          ))}
        </select>
      </label>
      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando consultas…
        </p>
      )}
      {state.kind === "error" && (
        <p role="alert" className="text-red-700">
          No pudimos cargar las consultas.
        </p>
      )}
      {state.kind === "ready" && state.data.items.length === 0 && (
        <p className="text-slate-600">
          No hay consultas{status ? ` ${INQUIRY_STATUS_LABELS[status].toLowerCase()}s` : ""}.
        </p>
      )}
      {state.kind === "ready" && state.data.items.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="min-w-full text-left text-sm">
            <caption className="sr-only">Consultas de compradores</caption>
            <thead className="bg-slate-100 text-slate-700">
              <tr>
                {["Oferta", "Comprador", "Estado", "Última actividad"].map((h) => (
                  <th key={h} scope="col" className="px-3 py-2 font-medium">
                    {h}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {state.data.items.map((i) => (
                <tr key={i.id} className="border-t border-slate-200">
                  <td className="px-3 py-2">
                    <Link href={`/inquiries/${i.id}`} className="text-sky-800 underline">
                      {i.offerTitle}
                    </Link>
                    {i.unread > 0 && (
                      <span className="ml-2 rounded-full bg-amber-200 px-2 text-xs">
                        {i.unread} {i.unread === 1 ? "mensaje nuevo" : "mensajes nuevos"}
                      </span>
                    )}
                  </td>
                  <td className="px-3 py-2">{i.buyerName ?? "(datos eliminados)"}</td>
                  <td className="px-3 py-2">{INQUIRY_STATUS_LABELS[i.status]}</td>
                  <td className="px-3 py-2">{formatDateTime(i.lastActivityAt)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {state.kind === "ready" && (
        <Pagination
          page={page}
          totalPages={state.data.totalPages}
          onChange={(p) => {
            setState({ kind: "loading" });
            setPage(p);
          }}
        />
      )}
    </div>
  );
}

/** Detalle de una consulta para la librería (OWNER y STAFF responden y cierran). */
export function BookstoreInquiryPanel({ inquiryId }: { inquiryId: string }) {
  const [state, setState] = useState<Load<Inquiry>>({ kind: "loading" });
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const calls = useMemo<ConversationCalls>(
    () => ({
      load: () => bookstoreInquiry(inquiryId),
      post: (body) => bookstoreInquiryPost(inquiryId, body),
      read: () => bookstoreInquiryRead(inquiryId),
      report: (reason) => bookstoreInquiryReport(inquiryId, reason),
    }),
    [inquiryId],
  );

  useEffect(() => {
    let active = true;
    bookstoreInquiry(inquiryId)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState(failed(err));
      });
    return () => {
      active = false;
    };
  }, [inquiryId]);

  async function close() {
    if (!window.confirm("¿Cerrar la consulta? Ninguna de las partes podrá enviar más mensajes.")) return;
    setClosing(true);
    setError(null);
    try {
      setState({ kind: "ready", data: await bookstoreInquiryClose(inquiryId) });
    } catch (err) {
      setError(errorMessage(err, "No pudimos cerrar la consulta. Intentá de nuevo."));
    } finally {
      setClosing(false);
    }
  }

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando consulta…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        {state.notFound ? "La consulta no existe." : "No pudimos cargar la consulta."}
      </p>
    );
  }
  const inquiry = state.data;
  return (
    <div className="space-y-4">
      <div>
        <Link href="/inquiries" className="text-sm text-sky-700 hover:underline">
          ← Consultas
        </Link>
        <h1 className="text-2xl font-semibold">Consulta sobre {inquiry.offerTitle}</h1>
        <p className="text-slate-600">
          {INQUIRY_STATUS_LABELS[inquiry.status]} · recibida el {formatDateTime(inquiry.createdAt)}
        </p>
      </div>
      <section aria-labelledby="comprador" className="rounded-lg border border-slate-200 bg-white p-4 text-sm">
        <h2 id="comprador" className="font-semibold">
          Comprador
        </h2>
        {inquiry.anonymized ? (
          <p className="text-slate-600">Los datos y los mensajes se borraron al vencer el plazo de conservación.</p>
        ) : (
          <p>
            {inquiry.buyerName} · {inquiry.buyerEmail}
          </p>
        )}
        <p className="text-xs text-slate-600">Usá estos datos solo para responder esta consulta.</p>
      </section>
      <Conversation
        key={inquiry.status}
        calls={calls}
        own="BOOKSTORE"
        otherLabel="Comprador"
        writeLabel="Responder al comprador"
        reloadKey={`${inquiryId}|${inquiry.status}`}
        emptyText="No hay mensajes."
        closedText="La consulta está cerrada."
      />
      {inquiry.writable && (
        <button type="button" onClick={close} disabled={closing} className={SECONDARY}>
          {closing ? "Cerrando…" : "Cerrar la consulta"}
        </button>
      )}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </div>
  );
}
