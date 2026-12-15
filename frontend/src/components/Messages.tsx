"use client";

import { useCallback, useEffect, useId, useState, type FormEvent } from "react";
import { errorMessage } from "@/lib/errors";
import {
  bookstoreMarkRead,
  bookstorePostMessage,
  bookstoreThread,
  buyerMarkRead,
  buyerPostMessage,
  buyerThread,
  MAX_MESSAGE_LENGTH,
  type MessageAuthor,
  type OrderMessage,
} from "@/lib/messages";

const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";

function formatDateTime(iso: string): string {
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("es-AR", { day: "2-digit", month: "2-digit", hour: "2-digit", minute: "2-digit" });
}

type Side = { kind: "buyer"; token: string } | { kind: "bookstore"; orderId: string };

function api(side: Side) {
  return side.kind === "buyer"
    ? {
        load: () => buyerThread(side.token),
        post: (body: string) => buyerPostMessage(side.token, body),
        read: () => buyerMarkRead(side.token),
      }
    : {
        load: () => bookstoreThread(side.orderId),
        post: (body: string) => bookstorePostMessage(side.orderId, body),
        read: () => bookstoreMarkRead(side.orderId),
      };
}

/** Llamadas de una conversación (pedido o consulta), vista por una de las partes. */
export interface ConversationCalls {
  load: () => Promise<ConversationThread>;
  post: (body: string) => Promise<OrderMessage>;
  read: () => Promise<void>;
}

/** Lo común a la conversación de un pedido y a la de una consulta. */
export interface ConversationThread {
  messages: OrderMessage[];
  unread: number;
  writable: boolean;
  writableUntil?: string | null;
}

interface ConversationProps {
  calls: ConversationCalls;
  own: MessageAuthor;
  otherLabel: string;
  writeLabel: string;
  /** Cambia cuando hay que recargar (otro pedido o consulta, o un cambio de estado). */
  reloadKey: string;
  emptyText: string;
  closedText: string;
}

/**
 * Conversación del pedido. Solo texto (React lo escapa; nunca se interpreta como HTML). Al abrirla se marca como leída.
 * Los avisos por email nunca incluyen el texto.
 */
export function OrderConversation({ side }: { side: Side }) {
  return (
    <Conversation
      calls={api(side)}
      own={side.kind === "buyer" ? "BUYER" : "BOOKSTORE"}
      otherLabel={side.kind === "buyer" ? "Librería" : "Comprador"}
      writeLabel={side.kind === "buyer" ? "Escribir a la librería" : "Escribir al comprador"}
      reloadKey={side.kind === "buyer" ? side.token : side.orderId}
      emptyText="Todavía no hay mensajes. Usalos solo para coordinar este pedido; no compartas datos de alumnos."
      closedText="La conversación está cerrada: pasaron 30 días desde que se cerró el pedido."
    />
  );
}

/** Conversación genérica: lista de mensajes de texto y formulario mientras esté abierta. */
export function Conversation({
  calls,
  own,
  otherLabel,
  writeLabel,
  reloadKey,
  emptyText,
  closedText,
}: ConversationProps) {
  const [thread, setThread] = useState<ConversationThread | null>(null);
  const [loadError, setLoadError] = useState(false);
  const [text, setText] = useState("");
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const fieldId = useId();

  const load = useCallback(() => {
    let active = true;
    calls
      .load()
      .then((data) => {
        if (!active) return;
        setThread(data);
        if (data.unread > 0) calls.read().catch(() => undefined);
      })
      .catch(() => {
        if (active) setLoadError(true);
      });
    return () => {
      active = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- se recarga por reloadKey, no por identidad del objeto
  }, [reloadKey]);

  useEffect(() => load(), [load]);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    const body = text.trim();
    setError(null);
    if (!body) return setError("Escribí un mensaje.");
    setSending(true);
    try {
      const message = await calls.post(body);
      setThread((t) => (t ? { ...t, messages: [...t.messages, message], unread: 0 } : t));
      setText("");
    } catch (err) {
      setError(errorMessage(err, "No pudimos enviar el mensaje. Intentá de nuevo."));
    } finally {
      setSending(false);
    }
  }

  return (
    <section aria-labelledby="mensajes" className="space-y-3 rounded-lg border border-slate-200 bg-white p-4">
      <h2 id="mensajes" className="font-semibold">
        Mensajes
      </h2>
      {loadError && (
        <p role="alert" className="text-red-700">
          No pudimos cargar los mensajes.
        </p>
      )}
      {!thread && !loadError && (
        <p role="status" className="text-slate-600">
          Cargando mensajes…
        </p>
      )}
      {thread && thread.messages.length === 0 && <p className="text-sm text-slate-600">{emptyText}</p>}
      {thread && thread.messages.length > 0 && (
        <ol className="space-y-2" aria-label="Conversación">
          {thread.messages.map((m) => (
            <li
              key={m.id}
              className={`max-w-prose rounded-md p-2 text-sm ${
                m.author === own ? "ml-auto bg-sky-50" : "bg-slate-100"
              }`}
            >
              <p className="text-xs text-slate-600">
                {m.author === own ? "Vos" : otherLabel} · {formatDateTime(m.createdAt)}
              </p>
              <p className="whitespace-pre-wrap break-words">{m.body}</p>
            </li>
          ))}
        </ol>
      )}
      {thread && thread.writable && (
        <form onSubmit={onSubmit} className="space-y-2">
          <label htmlFor={fieldId} className="text-sm font-medium">
            {writeLabel}
          </label>
          <textarea
            id={fieldId}
            value={text}
            onChange={(e) => setText(e.target.value)}
            maxLength={MAX_MESSAGE_LENGTH}
            rows={3}
            className="w-full rounded-md border border-slate-300 px-3 py-2"
          />
          <div className="flex items-center justify-between gap-2">
            <span className="text-xs text-slate-600">
              {text.length}/{MAX_MESSAGE_LENGTH}
              {thread.writableUntil && ` · podés escribir hasta el ${formatDateTime(thread.writableUntil)}`}
            </span>
            <button type="submit" disabled={sending} className={PRIMARY}>
              {sending ? "Enviando…" : "Enviar"}
            </button>
          </div>
        </form>
      )}
      {thread && !thread.writable && <p className="text-sm text-slate-600">{closedText}</p>}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}
