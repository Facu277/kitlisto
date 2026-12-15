"use client";

import Link from "next/link";
import { useCallback, useEffect, useId, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { formatPrice, type PageResult } from "@/lib/catalog";
import { errorMessage } from "@/lib/errors";
import type { PickupStore, PublicOfferDetail } from "@/lib/marketplace";
import {
  ACTION_LABELS,
  availableActions,
  bookstoreOrder,
  bookstoreOrders,
  cancelOrder,
  createOrder,
  currentOrder,
  estimatePayNow,
  isAwaitingPayment,
  isOrderToken,
  MAX_ORDER_QUANTITY,
  ORDER_STATUS_LABELS,
  orderAction,
  orderLinkPath,
  PAYMENT_METHOD_LABELS,
  PAYMENT_STATUS_LABELS,
  paymentOptions,
  payOrder,
  resendOrderLink,
  resolvePayment,
  type BookstoreOrderDetail,
  type BookstoreOrderSummary,
  type CreatedOrder,
  type OrderAction,
  type OrderItem,
  type OrderPayment,
  type OrderStatus,
  type PaymentMethod,
  type PublicOrder,
} from "@/lib/orders";
import { CATEGORY_LABELS, formatDate } from "@/lib/school-lists";
import { PROVINCE_LABELS, type Province } from "@/lib/stores";
import { bookstoreUnread } from "@/lib/messages";
import { OrderConversation } from "./Messages";
import { OrderJourney } from "./OrderJourney";
import { Pagination } from "./Pagination";
import { TIME_ZONE } from "@/lib/time";

const INPUT = "rounded-md border border-slate-300 px-3 py-2";
const PRIMARY = "rounded-md bg-sky-700 px-4 py-2 font-medium text-white hover:bg-sky-800 disabled:opacity-50";
const SECONDARY = "rounded-md border border-slate-300 px-4 py-2 hover:bg-slate-100 disabled:opacity-50";

function formatDateTime(iso: string | null): string {
  if (!iso) return "";
  const date = new Date(iso);
  return Number.isNaN(date.getTime())
    ? ""
    : date.toLocaleString("es-AR", {
        timeZone: TIME_ZONE,
        day: "2-digit",
        month: "2-digit",
        year: "numeric",
        hour: "2-digit",
        minute: "2-digit",
      });
}

/** Mensaje del backend para datos inválidos (texto seguro del servidor) o el genérico por código. */
function orderError(err: unknown, fallback: string): string {
  if (err instanceof ApiError && err.code === "ORDER_INVALID" && typeof err.problem?.detail === "string") {
    return err.problem.detail;
  }
  return errorMessage(err, fallback);
}

function newKey(): string {
  return crypto.randomUUID();
}

function storeLabel(s: PickupStore): string {
  return `${s.name} — ${s.addressLine}, ${s.city}, ${PROVINCE_LABELS[s.province as Province] ?? s.province}`;
}

// ---------------------------------------------------------------- comprador

/**
 * Formulario de reserva (en el local, seña u online según la oferta). Pide solo los datos mínimos del adulto responsable: nombre y un email o
 * teléfono. Nunca datos de alumnos. La clave de idempotencia se conserva entre reintentos del mismo envío.
 */
export function OrderForm({ detail }: { detail: PublicOfferDetail }) {
  const { offer, stores } = detail;
  const options = paymentOptions(offer);
  const [method, setMethod] = useState<PaymentMethod | null>(options[0] ?? null);
  const [quantity, setQuantity] = useState(1);
  const [storeId, setStoreId] = useState(stores.length === 1 ? stores[0]!.id : "");
  const [name, setName] = useState("");
  const [email, setEmail] = useState("");
  const [phone, setPhone] = useState("");
  const [accept, setAccept] = useState(false);
  const [key, setKey] = useState(newKey);
  const [sending, setSending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [created, setCreated] = useState<CreatedOrder | null>(null);
  const termsId = useId();

  if (!method) {
    return (
      <p className="rounded-md border border-slate-200 bg-slate-50 p-3 text-sm">
        Esta oferta no tiene formas de pago disponibles en KitListo. Consultá en la sucursal.
      </p>
    );
  }
  if (!offer.available) {
    return <p className="text-sm text-slate-700">Sin stock por ahora: no se puede reservar.</p>;
  }
  if (created) {
    return <OrderCreated created={created} />;
  }

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (!storeId) return setError("Elegí la sucursal de retiro.");
    if (name.trim().length < 2) return setError("Ingresá el nombre del adulto responsable.");
    if (!email.trim() && !phone.trim()) return setError("Ingresá un email o un teléfono de contacto.");
    if (!accept) return setError("Para reservar tenés que aceptar las condiciones.");
    setSending(true);
    try {
      const result = await createOrder(
        {
          offerId: offer.id,
          storeId,
          quantity,
          paymentMethod: method ?? "PAY_AT_STORE",
          buyerName: name.trim(),
          buyerEmail: email.trim() || null,
          buyerPhone: phone.trim() || null,
          acceptTerms: accept,
        },
        key,
      );
      setCreated(result);
    } catch (err) {
      // Error de datos: el próximo envío es otra solicitud (clave nueva). Error de red: se reintenta con la misma.
      if (err instanceof ApiError) setKey(newKey());
      setError(orderError(err, "No pudimos enviar el pedido. Revisá tu conexión e intentá de nuevo."));
    } finally {
      setSending(false);
    }
  }

  return (
    <form onSubmit={onSubmit} noValidate className="space-y-3 rounded-lg border border-slate-200 bg-white p-4">
      <h2 className="text-lg font-semibold">Reservar este kit</h2>
      <p className="text-sm text-slate-600">
        La librería tiene 48 horas para confirmar tu pedido. No pedimos datos de alumnos ni de tarjetas.
      </p>
      <div className="flex flex-wrap gap-3">
        <label className="flex flex-col text-sm">
          Cantidad de kits
          <select value={quantity} onChange={(e) => setQuantity(Number(e.target.value))} className={INPUT}>
            {Array.from({ length: MAX_ORDER_QUANTITY }, (_, i) => i + 1).map((n) => (
              <option key={n} value={n}>
                {n}
              </option>
            ))}
          </select>
        </label>
        <label className="flex min-w-64 flex-1 flex-col text-sm">
          Sucursal de retiro
          <select value={storeId} onChange={(e) => setStoreId(e.target.value)} className={INPUT} required>
            {stores.length > 1 && <option value="">Elegí una sucursal</option>}
            {stores.map((s) => (
              <option key={s.id} value={s.id}>
                {storeLabel(s)}
              </option>
            ))}
          </select>
        </label>
      </div>
      {options.length > 1 ? (
        <fieldset className="space-y-1">
          <legend className="text-sm font-medium">Forma de pago</legend>
          {options.map((m) => (
            <label key={m} className="flex items-center gap-2 text-sm">
              <input type="radio" name="metodo" value={m} checked={method === m} onChange={() => setMethod(m)} />
              {PAYMENT_METHOD_LABELS[m]}
            </label>
          ))}
        </fieldset>
      ) : (
        <p className="text-sm">Forma de pago: {PAYMENT_METHOD_LABELS[method]}</p>
      )}
      <PayEstimate
        total={Number(offer.price) * quantity}
        payNow={estimatePayNow(offer, method, quantity)}
        currency={offer.currency}
      />
      <fieldset className="space-y-2">
        <legend className="text-sm font-medium">Adulto responsable</legend>
        <label className="flex flex-col text-sm">
          Nombre y apellido
          <input
            value={name}
            onChange={(e) => setName(e.target.value)}
            maxLength={80}
            autoComplete="name"
            className={INPUT}
            required
          />
        </label>
        <div className="flex flex-wrap gap-3">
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
          <label className="flex min-w-56 flex-1 flex-col text-sm">
            Teléfono
            <input
              type="tel"
              value={phone}
              onChange={(e) => setPhone(e.target.value)}
              maxLength={20}
              autoComplete="tel"
              className={INPUT}
            />
          </label>
        </div>
        <p className="text-xs text-slate-600">Completá al menos uno: la librería lo usa solo para este pedido.</p>
      </fieldset>
      {/* Texto provisional: las condiciones de compra/reserva y el plazo de retención están PENDIENTES de revisión legal. */}
      <div id={termsId} className="rounded-md bg-slate-50 p-3 text-xs text-slate-700">
        <p className="font-medium">Condiciones de la reserva (versión provisional)</p>
        <ul className="ml-4 list-disc">
          <li>Vende {offer.seller.name}: la librería responde por los productos, el precio y el retiro.</li>
          {method !== "PAY_AT_STORE" && (
            <li>
              El pago se hace ahora y tenés 10 minutos para completarlo; si no, el pedido vence y se liberan los kits.
            </li>
          )}
          <li>El pedido queda pendiente hasta que la librería lo confirme (hasta 48 horas); si no, vence.</li>
          {method !== "PAY_AT_STORE" && (
            <li>Si el pedido se cancela, se rechaza o vence, se reembolsa todo lo pagado.</li>
          )}
          <li>Podés cancelarlo con tu enlace mientras la librería no haya empezado a prepararlo.</li>
          <li>Tu nombre y contacto se comparten con la librería solo para gestionar este pedido.</li>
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
        Acepto las condiciones de la reserva
      </label>
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      <button type="submit" disabled={sending} className={PRIMARY}>
        {sending ? "Enviando…" : "Reservar"}
      </button>
    </form>
  );
}

function PayEstimate({ total, payNow, currency }: { total: number; payNow: number; currency: string }) {
  return (
    <p className="text-sm font-medium">
      Total: {formatPrice(total.toFixed(2), currency)}
      {payNow > 0 &&
        ` · pagás ahora ${formatPrice(payNow.toFixed(2), currency)} y en el local ${formatPrice(
          (total - payNow).toFixed(2),
          currency,
        )}`}
    </p>
  );
}

/** Confirmación con el enlace privado: es la única forma de volver al pedido. */
function OrderCreated({ created }: { created: CreatedOrder }) {
  const [copied, setCopied] = useState(false);
  const path = orderLinkPath(created.accessToken);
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
      aria-labelledby="pedido-creado"
      className="space-y-3 rounded-lg border border-emerald-300 bg-emerald-50 p-4"
    >
      <h2 id="pedido-creado" className="text-lg font-semibold">
        Pedido {created.order.code} enviado
      </h2>
      {isAwaitingPayment(created.order.status) ? (
        <p>
          Para completar el pedido pagá {formatPrice(created.order.payment.payNow, created.order.currency)} en los
          próximos 10 minutos desde &quot;Ver mi pedido&quot;. Si no, el pedido vence.
        </p>
      ) : (
        <p>
          {ORDER_STATUS_LABELS[created.order.status]}. Total {formatPrice(created.order.total, created.order.currency)},
          a pagar en el local.
        </p>
      )}
      <p className="font-medium">
        Guardá este enlace: es la única forma de ver o cancelar tu pedido. Quien lo tenga puede verlo.
      </p>
      <div className="flex flex-wrap items-center gap-2">
        <input
          readOnly
          value={url}
          aria-label="Enlace privado del pedido"
          className={`${INPUT} min-w-72 flex-1 bg-white`}
        />
        <button type="button" onClick={copy} className={SECONDARY}>
          {copied ? "Copiado" : "Copiar enlace"}
        </button>
        <Link href={path} className={PRIMARY}>
          {isAwaitingPayment(created.order.status) ? "Ver mi pedido y pagar" : "Ver mi pedido"}
        </Link>
      </div>
      {created.order.buyer.email && <p className="text-sm text-slate-600">También te lo enviamos por email.</p>}
    </section>
  );
}

function ItemsTable({ items, caption }: { items: OrderItem[]; caption: string }) {
  return (
    <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
      <table className="min-w-full text-left text-sm">
        <caption className="sr-only">{caption}</caption>
        <thead className="bg-slate-100 text-slate-700">
          <tr>
            <th scope="col" className="px-3 py-2 font-medium">
              Artículo de la lista
            </th>
            <th scope="col" className="px-3 py-2 font-medium">
              Producto del kit
            </th>
          </tr>
        </thead>
        <tbody>
          {items.map((i) => (
            <tr key={i.position} className="border-t border-slate-200 align-top">
              <th scope="row" className="px-3 py-2 font-normal">
                <div className="font-medium">{i.description}</div>
                <div className="text-slate-600">
                  {CATEGORY_LABELS[i.category]} · {i.mandatory ? "Obligatorio" : "Opcional"} · pide{" "}
                  {i.requestedQuantity}
                </div>
              </th>
              <td className="px-3 py-2">
                {i.productName ? (
                  `${i.productName}${i.productBrand ? ` (${i.productBrand})` : ""} × ${i.productQuantity}`
                ) : (
                  <span className="text-slate-500">No incluido</span>
                )}
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

type Load<T> = { kind: "loading" } | { kind: "ready"; data: T } | { kind: "error"; notFound: boolean };

/** Página privada del pedido (enlace). El token viaja en una cabecera, nunca en la URL de la API. */
export function BuyerOrder({ token }: { token: string }) {
  const valid = isOrderToken(token);
  const [state, setState] = useState<Load<PublicOrder>>(
    valid ? { kind: "loading" } : { kind: "error", notFound: true },
  );
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [confirming, setConfirming] = useState(false);

  useEffect(() => {
    if (!valid) return;
    let active = true;
    currentOrder(token)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState({ kind: "error", notFound: err instanceof ApiError && err.status === 404 });
      });
    return () => {
      active = false;
    };
  }, [token, valid]);

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando tu pedido…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <div role="alert" className="space-y-2">
        <p className="text-red-700">
          {state.notFound
            ? "No encontramos un pedido con este enlace. Revisá que esté completo; si el pedido es antiguo, sus datos pueden haberse eliminado."
            : "No pudimos cargar el pedido. Intentá de nuevo."}
        </p>
        <Link href="/kits" className="text-sky-800 underline">
          Ir a buscar kits
        </Link>
        {state.notFound && <ResendLinkForm />}
      </div>
    );
  }

  const order = state.data;

  async function cancel() {
    setBusy(true);
    setError(null);
    try {
      setState({ kind: "ready", data: await cancelOrder(token) });
      setConfirming(false);
    } catch (err) {
      setError(errorMessage(err, "No pudimos cancelar el pedido. Intentá de nuevo."));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-5">
      <div>
        <h1 className="text-2xl font-semibold">Pedido {order.code}</h1>
        <p className="text-lg">
          Estado: <strong>{ORDER_STATUS_LABELS[order.status]}</strong>
        </p>
        {order.expiresAt && order.status === "REQUESTED" && (
          <p className="text-sm text-slate-600">
            La librería tiene hasta el {formatDateTime(order.expiresAt)} para confirmarlo.
          </p>
        )}
        {order.rejectReason && <p className="text-sm text-slate-700">Motivo de la librería: {order.rejectReason}</p>}
      </div>
      <OrderJourney status={order.status} />
      <section aria-labelledby="resumen" className="space-y-1 rounded-lg border border-slate-200 bg-white p-4">
        <h2 id="resumen" className="font-semibold">
          {order.offerTitle}
        </h2>
        <p className="text-sm text-slate-600">{order.listLabel}</p>
        <p>
          Vende: <strong>{order.sellerName}</strong>. La librería es la vendedora y responde por los productos, el
          precio y el retiro.
        </p>
        <p>
          {order.quantity} {order.quantity === 1 ? "kit" : "kits"} × {formatPrice(order.unitPrice, order.currency)} ={" "}
          <strong>{formatPrice(order.total, order.currency)}</strong>
        </p>
        <PaymentLines payment={order.payment} method={order.paymentMethod} currency={order.currency} />
        <p>
          Retiro: {order.pickup.name}, {order.pickup.address}
          {order.pickup.notes ? ` (${order.pickup.notes})` : ""}
        </p>
        <p className="text-sm text-slate-600">
          A nombre de {order.buyer.name}
          {order.buyer.email ? ` · ${order.buyer.email}` : ""}
          {order.buyer.phone ? ` · ${order.buyer.phone}` : ""} · pedido el {formatDate(order.createdAt)}
        </p>
      </section>
      {isAwaitingPayment(order.status) && (
        <SimulatedPayment token={token} order={order} onChange={(data) => setState({ kind: "ready", data })} />
      )}
      <ItemsTable items={order.items} caption="Composición del kit pedido" />
      <OrderConversation side={{ kind: "buyer", token }} />
      {order.cancellable && !confirming && (
        <button type="button" onClick={() => setConfirming(true)} className={SECONDARY}>
          Cancelar pedido
        </button>
      )}
      {order.cancellable && confirming && (
        <div role="group" aria-label="Confirmar cancelación" className="flex flex-wrap items-center gap-2">
          <span>¿Seguro que querés cancelar el pedido?</span>
          <button type="button" onClick={cancel} disabled={busy} className={PRIMARY}>
            Sí, cancelar
          </button>
          <button type="button" onClick={() => setConfirming(false)} disabled={busy} className={SECONDARY}>
            No
          </button>
        </div>
      )}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </div>
  );
}

/** Montos del pedido según la forma de pago, más los intentos de cobro simulados. */
function PaymentLines({
  payment,
  method,
  currency,
}: {
  payment: OrderPayment;
  method: PaymentMethod;
  currency: string;
}) {
  return (
    <div className="text-sm">
      <p>
        {PAYMENT_METHOD_LABELS[method]}
        {method !== "PAY_AT_STORE" &&
          ` · a pagar al pedir ${formatPrice(payment.payNow, currency)} · pagado ${formatPrice(payment.paid, currency)}`}
        {` · saldo en el local ${formatPrice(payment.payAtStore, currency)}`}
      </p>
      {payment.attempts.length > 0 && (
        <ul className="ml-4 list-disc text-slate-600">
          {payment.attempts.map((a) => (
            <li key={a.id}>
              Pago simulado de {formatPrice(a.amount, currency)}: {PAYMENT_STATUS_LABELS[a.status]} (
              {formatDateTime(a.updatedAt)})
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function useRemaining(deadline: string | null): number | null {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);
  }, []);
  if (!deadline) return null;
  return Math.max(0, Math.floor((new Date(deadline).getTime() - now) / 1000));
}

/**
 * Pantalla de pago SIMULADO: no se mueve dinero real ni se piden datos de tarjeta. El comprador elige el resultado
 * (aprobado, rechazado o pendiente) y puede resolver después un pago pendiente, dentro del plazo de 10 minutos.
 */
function SimulatedPayment({
  token,
  order,
  onChange,
}: {
  token: string;
  order: PublicOrder;
  onChange: (order: PublicOrder) => void;
}) {
  const [key, setKey] = useState(newKey);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const remaining = useRemaining(order.expiresAt);
  const pending = order.payment.attempts.find((a) => a.status === "PENDING");

  async function run(action: () => Promise<PublicOrder>, renewKey: boolean) {
    setBusy(true);
    setError(null);
    try {
      onChange(await action());
      if (renewKey) setKey(newKey());
    } catch (err) {
      if (renewKey && err instanceof ApiError) setKey(newKey());
      setError(errorMessage(err, "No pudimos registrar el pago simulado. Intentá de nuevo."));
      if (err instanceof ApiError && err.status === 409) {
        currentOrder(token)
          .then(onChange)
          .catch(() => undefined);
      }
    } finally {
      setBusy(false);
    }
  }

  const minutes =
    remaining === null ? null : `${Math.floor(remaining / 60)}:${String(remaining % 60).padStart(2, "0")}`;
  return (
    <section aria-labelledby="pago-simulado" className="space-y-3 rounded-lg border-2 border-amber-400 bg-amber-50 p-4">
      <h2 id="pago-simulado" className="text-lg font-semibold">
        Pago simulado — no se mueve dinero real
      </h2>
      <p>
        Monto a pagar ahora: <strong>{formatPrice(order.payment.payNow, order.currency)}</strong>
        {minutes !== null && (
          <>
            {" "}
            · tiempo restante <span aria-live="polite">{minutes}</span>
          </>
        )}
      </p>
      <p className="text-sm text-slate-700">
        Esta pantalla reemplaza a una pasarela de pagos solo en el entorno de prueba: elegí el resultado que querés
        simular. No ingreses datos de tarjetas.
      </p>
      {pending ? (
        <div className="flex flex-wrap items-center gap-2">
          <span>Hay un pago pendiente.</span>
          <button
            type="button"
            disabled={busy}
            onClick={() => run(() => resolvePayment(token, pending.id, "APPROVED"), false)}
            className={PRIMARY}
          >
            Aprobar pago pendiente
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={() => run(() => resolvePayment(token, pending.id, "REJECTED"), false)}
            className={SECONDARY}
          >
            Rechazar pago pendiente
          </button>
        </div>
      ) : (
        <div className="flex flex-wrap gap-2">
          <button
            type="button"
            disabled={busy || remaining === 0}
            onClick={() => run(() => payOrder(token, "APPROVED", key), true)}
            className={PRIMARY}
          >
            Aprobar pago
          </button>
          <button
            type="button"
            disabled={busy || remaining === 0}
            onClick={() => run(() => payOrder(token, "REJECTED", key), true)}
            className={SECONDARY}
          >
            Rechazar pago
          </button>
          <button
            type="button"
            disabled={busy || remaining === 0}
            onClick={() => run(() => payOrder(token, "PENDING", key), true)}
            className={SECONDARY}
          >
            Dejar pendiente
          </button>
        </div>
      )}
      {remaining === 0 && <p className="text-sm">El plazo terminó: recargá la página para ver el estado del pedido.</p>}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </section>
  );
}

/**
 * Pide reenviar el enlace privado al email del pedido. La respuesta es siempre la misma, exista o no el pedido, para no
 * revelar pedidos ni emails. Si el comprador dejó solo teléfono, tiene que pedírselo a la librería.
 */
export function ResendLinkForm() {
  const [code, setCode] = useState("");
  const [email, setEmail] = useState("");
  const [sending, setSending] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    setError(null);
    if (!/^KL-[0-9A-Fa-f]{8}$/.test(code.trim())) return setError("El código tiene el formato KL-XXXXXXXX.");
    if (!email.trim()) return setError("Ingresá el email que dejaste al pedir.");
    setSending(true);
    try {
      await resendOrderLink(code, email);
      setDone(true);
    } catch (err) {
      setError(orderError(err, "No pudimos procesar la solicitud. Intentá de nuevo en unos minutos."));
    } finally {
      setSending(false);
    }
  }

  if (done) {
    return (
      <p role="status" className="rounded-md bg-slate-50 p-3 text-sm">
        Si el código y el email coinciden con un pedido, te enviamos un enlace nuevo. El enlace anterior deja de
        funcionar.
      </p>
    );
  }
  return (
    <form onSubmit={onSubmit} noValidate className="space-y-2 rounded-lg border border-slate-200 bg-white p-4">
      <h2 className="font-semibold">¿Perdiste el enlace de tu pedido?</h2>
      <p className="text-sm text-slate-600">
        Ingresá el código del pedido y el email que dejaste. Si solo dejaste teléfono, pedile el enlace a la librería.
      </p>
      <div className="flex flex-wrap gap-3">
        <label className="flex flex-col text-sm">
          Código del pedido
          <input value={code} onChange={(e) => setCode(e.target.value)} maxLength={11} className={INPUT} />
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
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
      <button type="submit" disabled={sending} className={PRIMARY}>
        {sending ? "Enviando…" : "Enviarme un enlace nuevo"}
      </button>
    </form>
  );
}

// ---------------------------------------------------------------- librería

const FILTERS: (OrderStatus | null)[] = [
  null,
  "AWAITING_DEPOSIT",
  "AWAITING_ONLINE_PAYMENT",
  "REQUESTED",
  "CONFIRMED",
  "PREPARING",
  "READY_FOR_PICKUP",
  "COMPLETED",
];

/** Pedidos recibidos, del más nuevo al más viejo, con filtro por estado. */
export function BookstoreOrderList() {
  const [status, setStatus] = useState<OrderStatus | null>(null);
  const [page, setPage] = useState(0);
  const [state, setState] = useState<Load<PageResult<BookstoreOrderSummary>>>({ kind: "loading" });
  const [unread, setUnread] = useState<Record<string, number>>({});

  useEffect(() => {
    let active = true;
    bookstoreUnread()
      .then((data) => {
        if (active) setUnread(Object.fromEntries(data.orders.map((o) => [o.orderId, o.unread])));
      })
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    let active = true;
    bookstoreOrders(status, page)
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
            setStatus((e.target.value || null) as OrderStatus | null);
          }}
          className={INPUT}
        >
          {FILTERS.map((f) => (
            <option key={f ?? "all"} value={f ?? ""}>
              {f ? ORDER_STATUS_LABELS[f] : "Todos"}
            </option>
          ))}
        </select>
      </label>
      {state.kind === "loading" && (
        <p role="status" className="text-slate-600">
          Cargando pedidos…
        </p>
      )}
      {state.kind === "error" && (
        <p role="alert" className="text-red-700">
          No pudimos cargar los pedidos.
        </p>
      )}
      {state.kind === "ready" && state.data.items.length === 0 && (
        <p className="text-slate-600">No hay pedidos{status ? " en ese estado" : " todavía"}.</p>
      )}
      {state.kind === "ready" && state.data.items.length > 0 && (
        <div className="overflow-x-auto rounded-lg border border-slate-200 bg-white">
          <table className="min-w-full text-left text-sm">
            <caption className="sr-only">Pedidos de la librería</caption>
            <thead className="bg-slate-100 text-slate-700">
              <tr>
                {["Pedido", "Estado", "Kit", "Comprador", "Retiro", "Total", "Fecha"].map((h) => (
                  <th key={h} scope="col" className="px-3 py-2 font-medium">
                    {h}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody>
              {state.data.items.map((o) => (
                <tr key={o.id} className="border-t border-slate-200">
                  <td className="px-3 py-2">
                    <Link href={`/orders/${o.id}`} className="text-sky-800 underline">
                      {o.code}
                    </Link>
                    {unread[o.id] ? (
                      <span className="ml-2 rounded-full bg-amber-200 px-2 text-xs">
                        {unread[o.id]} {unread[o.id] === 1 ? "mensaje nuevo" : "mensajes nuevos"}
                      </span>
                    ) : null}
                  </td>
                  <td className="px-3 py-2">{ORDER_STATUS_LABELS[o.status]}</td>
                  <td className="px-3 py-2">
                    {o.offerTitle} × {o.quantity}
                  </td>
                  <td className="px-3 py-2">{o.buyerName ?? "(datos eliminados)"}</td>
                  <td className="px-3 py-2">{o.storeName}</td>
                  <td className="px-3 py-2">{formatPrice(o.total, o.currency)}</td>
                  <td className="px-3 py-2">{formatDateTime(o.createdAt)}</td>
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

/** Detalle de un pedido con los datos de contacto y las acciones que corresponden al estado y al rol. */
export function BookstoreOrderPanel({ orderId, isOwner }: { orderId: string; isOwner: boolean }) {
  const [state, setState] = useState<Load<BookstoreOrderDetail>>({ kind: "loading" });
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState("");

  const load = useCallback(() => {
    let active = true;
    bookstoreOrder(orderId)
      .then((data) => {
        if (active) setState({ kind: "ready", data });
      })
      .catch((err: unknown) => {
        if (active) setState({ kind: "error", notFound: err instanceof ApiError && err.status === 404 });
      });
    return () => {
      active = false;
    };
  }, [orderId]);

  useEffect(() => load(), [load]);

  if (state.kind === "loading") {
    return (
      <p role="status" className="text-slate-600">
        Cargando pedido…
      </p>
    );
  }
  if (state.kind === "error") {
    return (
      <p role="alert" className="text-red-700">
        {state.notFound ? "No encontramos ese pedido." : "No pudimos cargar el pedido."}
      </p>
    );
  }
  const order = state.data;
  const actions = availableActions(order.status, isOwner);

  async function run(action: OrderAction) {
    setBusy(true);
    setError(null);
    try {
      setState({ kind: "ready", data: await orderAction(orderId, action, reason) });
      setRejecting(false);
      setReason("");
    } catch (err) {
      setError(errorMessage(err, "No pudimos actualizar el pedido. Intentá de nuevo."));
      if (err instanceof ApiError && err.status === 409) load();
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="space-y-5">
      <div>
        <Link href="/orders" className="text-sm text-sky-700 hover:underline">
          ← Pedidos
        </Link>
        <h1 className="text-2xl font-semibold">Pedido {order.code}</h1>
        <p>
          Estado: <strong>{ORDER_STATUS_LABELS[order.status]}</strong>
          {order.expiresAt &&
            order.status === "REQUESTED" &&
            ` · confirmar antes del ${formatDateTime(order.expiresAt)}`}
        </p>
        {order.rejectReason && <p className="text-sm text-slate-700">Motivo del rechazo: {order.rejectReason}</p>}
      </div>
      <OrderJourney status={order.status} />
      <section aria-labelledby="comprador" className="space-y-1 rounded-lg border border-slate-200 bg-white p-4">
        <h2 id="comprador" className="font-semibold">
          Adulto responsable
        </h2>
        {order.anonymized ? (
          <p className="text-slate-600">Los datos de contacto se eliminaron al vencer el plazo de conservación.</p>
        ) : (
          <>
            <p>{order.buyer.name}</p>
            {order.buyer.email && <p>Email: {order.buyer.email}</p>}
            {order.buyer.phone && <p>Teléfono: {order.buyer.phone}</p>}
            {order.whatsappUrl && (
              <p>
                <a
                  href={order.whatsappUrl}
                  target="_blank"
                  rel="noopener noreferrer"
                  className="text-sky-800 underline"
                >
                  Abrir WhatsApp con un mensaje sugerido
                </a>{" "}
                <span className="text-xs text-slate-600">(no se envía nada automáticamente)</span>
              </p>
            )}
            <p className="text-xs text-slate-600">Usalos solo para gestionar este pedido.</p>
          </>
        )}
      </section>
      <section aria-labelledby="detalle" className="space-y-1">
        <h2 id="detalle" className="font-semibold">
          {order.offerTitle} × {order.quantity}
        </h2>
        <p className="text-sm text-slate-600">{order.listLabel}</p>
        <p>
          Total {formatPrice(order.total, order.currency)} ({formatPrice(order.unitPrice, order.currency)} por kit)
        </p>
        <PaymentLines payment={order.payment} method={order.paymentMethod} currency={order.currency} />
        <p>
          Retiro: {order.pickup.name}, {order.pickup.address}
        </p>
        <p className="text-sm text-slate-600">Pedido el {formatDateTime(order.createdAt)}</p>
      </section>
      <ItemsTable items={order.items} caption="Composición del kit pedido" />
      <OrderConversation side={{ kind: "bookstore", orderId }} />
      {actions.length > 0 && (
        <div className="flex flex-wrap items-center gap-2">
          {actions
            .filter((a) => a !== "reject")
            .map((a) => (
              <button key={a} type="button" onClick={() => run(a)} disabled={busy} className={PRIMARY}>
                {ACTION_LABELS[a]}
              </button>
            ))}
          {actions.includes("reject") && !rejecting && (
            <button type="button" onClick={() => setRejecting(true)} disabled={busy} className={SECONDARY}>
              {ACTION_LABELS.reject}
            </button>
          )}
        </div>
      )}
      {rejecting && (
        <div className="space-y-2 rounded-lg border border-slate-200 bg-white p-3">
          <label className="flex flex-col text-sm">
            Motivo (lo ve el comprador; opcional)
            <input value={reason} onChange={(e) => setReason(e.target.value)} maxLength={300} className={INPUT} />
          </label>
          <div className="flex gap-2">
            <button type="button" onClick={() => run("reject")} disabled={busy} className={PRIMARY}>
              Confirmar rechazo
            </button>
            <button type="button" onClick={() => setRejecting(false)} disabled={busy} className={SECONDARY}>
              Volver
            </button>
          </div>
        </div>
      )}
      {isAwaitingPayment(order.status) && (
        <p className="text-sm text-slate-600">
          El comprador todavía no completó el pago: podrás confirmarlo cuando el pago esté aprobado.
        </p>
      )}
      {!isOwner && order.status === "REQUESTED" && (
        <p className="text-sm text-slate-600">Solo la persona propietaria puede confirmar o rechazar pedidos.</p>
      )}
      {error && (
        <p role="alert" className="text-red-700">
          {error}
        </p>
      )}
    </div>
  );
}
